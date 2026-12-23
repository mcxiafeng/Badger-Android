"""Publication boundary regressions; GitHub and Android tools remain mocked."""
import contextlib
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from datetime import date, timedelta
from unittest.mock import Mock, patch

from tools import release_channels as rc
from tools.tests.test_release_channels import (
    BASE, FRIDAY, OTHER_SHA, SATURDAY, SHA, SUNDAY, THURSDAY, TODAY,
    fake_room_schemas, fake_services, first_trail_plan, forged_first_trail_plans, plan, public_manifest, release,
)

CERTIFICATE = "c" * 64


class PublishTests(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.item = plan()
        self.git, self.gh = fake_services()
        self.git.show.return_value = "## 修复\n- 已修复的问题"
        self.mapping = self.root / rc.MAPPING
        self.mapping.write_bytes(b"top.example.Model -> a:\n" * 5000)
        self.captured = {}
        self.gh.release_call.side_effect = self.record_release
        verifier = patch.object(rc, "verify_apks")
        self.verifier = verifier.start()
        self.addCleanup(verifier.stop)
        for abi in rc.ABIS:
            (self.root / rc.apk_name(self.item, abi)).write_bytes(b"APK fixture " + abi.encode())

    def record_release(self, operation, tag, *args):
        if operation == "create":
            self.captured["notes"] = Path(args[args.index("--notes-file") + 1]).read_text(encoding="utf-8")
        if operation == "upload":
            files = [Path(arg) for arg in args if arg != "--clobber"]
            manifest_path = next(path for path in files if path.name == rc.MANIFEST)
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.captured["manifest"] = manifest
            self.captured["sums"] = next(path for path in files if path.name == rc.CHECKSUMS).read_text()
            assets = [dict(name=path.name, size=path.stat().st_size, state="uploaded") for path in files]
            self.gh.releases.return_value = [release(manifest, draft=True, assets=assets)]
        if "--draft=true" in args and self.gh.releases.return_value:
            self.gh.releases.return_value[0]["draft"] = True
        if "--draft=false" in args:
            self.gh.releases.return_value[0]["draft"] = False
            self.git.tag_sha.side_effect = None
            self.git.tag_sha.return_value = self.captured["manifest"]["sha"]

    def publish(self, item=None, directory=None, today=TODAY):
        rc.publish(item or self.item, directory or self.root, self.git, self.gh, today,
                   mapping=self.mapping, expected_cert_sha256=CERTIFICATE, sdk=self.root / "sdk")

    def assert_not_promoted(self):
        self.assertFalse(any("--draft=false" in call.args for call in self.gh.release_call.call_args_list))

    def manifest_adapter(self, texts):
        pages = texts if isinstance(texts, dict) else {"foxfire": texts}

        def download(args):
            directory = Path(args[args.index("--dir") + 1])
            (directory / rc.MANIFEST).write_text(pages.get(args[3], ""), encoding="utf-8")
            return ""
        with patch.dict(os.environ, {"GH_TOKEN": "fixture", "GH_REPO": "owner/repo",
                                     "GITHUB_REPOSITORY": "owner/repo"}):
            return rc.GitHub(runner=Mock(side_effect=download))

    def test_assets_include_real_hashes_and_sizes(self):
        paths, records = rc.apk_assets(self.root, self.item)
        self.assertEqual({item["abi"] for item in records}, set(rc.ABIS))
        for path, item in zip(paths, records):
            self.assertEqual(item["sha256"], hashlib.sha256(path.read_bytes()).hexdigest())
            self.assertEqual(item["size"], path.stat().st_size)

    def test_missing_duplicate_and_wrong_channel_apks_rejected(self):
        path = next(self.root.glob("*.apk"))
        original = path.read_bytes()
        path.unlink()
        with self.assertRaisesRegex(rc.ReleaseError, "Exactly three"):
            rc.apk_assets(self.root, self.item)
        path.write_bytes(original)
        path.rename(path.with_name(path.name.replace("-foxfire-arm", "-hearth-arm")))
        with self.assertRaisesRegex(rc.ReleaseError, "filename"):
            rc.apk_assets(self.root, self.item)

    def test_timestamp_suffixed_apk_is_not_a_new_scheme_asset(self):
        path = next(self.root.glob("*.apk"))
        path.rename(path.with_name(path.stem + "-20261206-1230.apk"))
        with self.assertRaisesRegex(rc.ReleaseError, "filename"):
            rc.apk_assets(self.root, self.item)

    def test_duplicate_abi_rejected_even_with_three_files(self):
        paths = sorted(self.root.glob("*.apk"))
        paths[-1].unlink()
        nested = self.root / "duplicate"
        nested.mkdir()
        (nested / paths[0].name).write_bytes(b"duplicate")
        with self.assertRaisesRegex(rc.ReleaseError, "Duplicate ABI"):
            rc.apk_assets(self.root, self.item)

    def test_upload_failure_never_publishes_draft(self):
        def fail_upload(operation, *args):
            if operation == "upload":
                raise rc.ReleaseError("network upload failed")
        self.gh.release_call.side_effect = fail_upload
        with self.assertRaisesRegex(rc.ReleaseError, "upload failed"):
            self.publish()
        calls = [call.args for call in self.gh.release_call.call_args_list]
        self.assertEqual(calls[0][0], "create")
        self.assertIn("--draft", calls[0])
        self.assertIn(SHA, calls[0])
        self.assert_not_promoted()

    def test_success_uploads_six_assets_and_mapping_checksum_before_publishing(self):
        self.publish()
        manifest = self.captured["manifest"]
        self.assertEqual(manifest["sha"], SHA)
        self.assertEqual(len(manifest["apks"]), 3)
        self.assertEqual(manifest["mapping"], rc.file_record(self.mapping))
        self.assertGreater(manifest["mapping"]["size"], 100000)
        self.assertEqual(len(self.captured["sums"].splitlines()), 4)
        self.assertIn(manifest["mapping"]["sha256"] + "  mapping.txt\n", self.captured["sums"])
        self.assertIn("来源提交：" + SHA, self.captured["notes"])
        self.assertIn("已修复的问题", self.captured["notes"])
        self.assertNotIn(str(self.root), json.dumps(manifest))
        self.assertEqual(len(self.gh.releases.return_value[0]["assets"]), 6)
        self.verifier.assert_called_once_with(self.item, self.root, self.root / "sdk", CERTIFICATE)
        self.assertIn("--prerelease=true", self.gh.release_call.call_args.args)
        self.assertIn("--latest=false", self.gh.release_call.call_args.args)

    def test_matching_draft_retry_does_not_create_another_release(self):
        self.gh.releases.return_value = [release(self.item, draft=True)]
        self.gh.manifest.side_effect = None
        self.gh.manifest.return_value = dict(self.item)
        self.publish()
        self.assertEqual([call.args[0] for call in self.gh.release_call.call_args_list],
                         ["edit", "edit", "upload", "edit"])
        self.assertFalse(self.gh.releases.return_value[0]["draft"])

    def test_incomplete_trail_draft_manifest_retries_through_actual_adapter(self):
        source = plan()
        item = plan(channel="trail", source_tag="foxfire")
        for path in self.root.glob("*.apk"):
            path.unlink()
        for abi in rc.ABIS:
            (self.root / rc.apk_name(item, abi)).write_bytes(b"APK fixture " + abi.encode())
        for state, size, text in (("starter", 0, ""), ("uploaded", 0, ""),
                                  ("uploaded", 10, '{"sha":')):
            with self.subTest(state=state, size=size):
                self.gh.release_call.reset_mock()
                self.git.tag_sha.side_effect = lambda tag: {source["tag"]: SHA}.get(tag)
                adapter = self.manifest_adapter({source["tag"]: json.dumps(public_manifest(source)),
                                                 item["tag"]: text})
                self.gh.manifest.side_effect = adapter.manifest
                assets = [dict(name=rc.MANIFEST, size=size, state=state)]
                self.gh.releases.return_value = [release(source), release(item, draft=True, assets=assets)]
                restored = rc.resume(item, self.git, self.gh, TODAY)
                self.publish(restored)
                self.assertEqual([call.args[0] for call in self.gh.release_call.call_args_list],
                                 ["edit", "upload", "edit"])
                self.assertEqual(len(self.gh.releases.return_value[0]["assets"]), 6)
                if state == "starter" or size == 0:
                    adapter.runner.assert_called_once()

    def test_rolling_draft_with_stale_manifest_is_replaced_without_fetching_it(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        adapter = self.manifest_adapter({rc.FOXFIRE_TAG: json.dumps(public_manifest(old))})
        self.gh.manifest.side_effect = adapter.manifest
        self.gh.releases.return_value = [release(old, draft=True)]
        self.git.tag_sha.side_effect = None
        self.git.tag_sha.return_value = SHA
        self.publish()
        adapter.runner.assert_not_called()
        self.assertEqual([call.args[0] for call in self.gh.release_call.call_args_list],
                         ["edit", "edit", "delete-asset", "delete-asset", "delete-asset", "upload", "edit"])
        self.assertEqual(len(self.gh.releases.return_value[0]["assets"]), 6)
        self.assertEqual(self.captured["manifest"]["sha"], SHA)

    def test_rolling_draft_stale_assets_are_deleted_before_upload(self):
        entry = release(self.item, draft=True)
        entry["assets"].append(dict(name="unverified.apk", size=10, state="uploaded"))
        self.gh.releases.return_value = [entry]
        self.publish()
        deletes = [call.args for call in self.gh.release_call.call_args_list
                   if call.args[0] == "delete-asset"]
        self.assertEqual(deletes, [("delete-asset", "foxfire", "unverified.apk")])
        self.assertEqual(len(self.gh.releases.return_value[0]["assets"]), 6)

    def test_post_upload_incomplete_or_changed_remote_state_is_not_published(self):
        mutations = {
            "missing": lambda entry: entry["assets"].pop(),
            "extra": lambda entry: entry["assets"].append(dict(name="extra.apk", size=1, state="uploaded")),
            "starter": lambda entry: entry["assets"][0].update(state="starter"),
            "apk size": lambda entry: entry["assets"][0].update(size=1),
            "checksum size": lambda entry: entry["assets"][-1].update(size=1),
            "target": lambda entry: entry.update(target_commitish=OTHER_SHA),
            "published": lambda entry: entry.update(draft=False),
        }
        for name, mutate in mutations.items():
            def action(operation, tag, *args):
                self.record_release(operation, tag, *args)
                if operation == "upload":
                    mutate(self.gh.releases.return_value[0])
            self.gh.releases.return_value = []
            self.gh.release_call.reset_mock()
            self.gh.release_call.side_effect = action
            with self.subTest(name=name), self.assertRaises(rc.ReleaseError):
                self.publish()
            self.assert_not_promoted()

    def test_tag_change_during_upload_prevents_publication(self):
        def action(operation, tag, *args):
            self.record_release(operation, tag, *args)
            if operation == "upload":
                self.git.tag_sha.side_effect = None
                self.git.tag_sha.return_value = OTHER_SHA
        self.gh.release_call.side_effect = action
        with self.assertRaisesRegex(rc.ReleaseError, "Tag changed"):
            self.publish()
        self.assert_not_promoted()

    def test_hearth_publishes_stable_and_latest(self):
        item = plan("hearth", TODAY)
        for path in self.root.glob("*.apk"):
            path.unlink()
        for abi in rc.ABIS:
            (self.root / rc.apk_name(item, abi)).write_bytes(b"APK")
        self.publish(item)
        calls = [call.args for call in self.gh.release_call.call_args_list]
        self.assertEqual(calls[0][calls[0].index("--title") + 1], "Badger 0.1.0")
        self.assertIn("--prerelease=false", self.gh.release_call.call_args.args)
        self.assertIn("--latest=true", self.gh.release_call.call_args.args)

    def test_published_retry_makes_no_mutating_calls(self):
        self.git, self.gh = fake_services([self.item])
        self.publish(directory=self.root / "does-not-exist")
        self.gh.release_call.assert_not_called()
        self.verifier.assert_not_called()

    def test_tampered_plan_rejected_before_mutation(self):
        for changes in ({"gradle_task": "arbitrary"}, {"variant": "debug"},
                        {"version_code": True}, {"date": TODAY.isoformat()},
                        {"sha": "--evil"}, {"tag": "v0.9.0"}):
            with self.subTest(changes=changes), self.assertRaises(rc.ReleaseError):
                self.publish(dict(self.item, **changes))
        self.gh.release_call.assert_not_called()

    def stage_first_trail_apks(self):
        item = first_trail_plan()
        self.git.properties.return_value = ("1.0.0", 3)
        for abi in rc.ABIS:
            (self.root / rc.apk_name(self.item, abi)).rename(self.root / rc.apk_name(item, abi))
        return item

    def test_first_trail_signature_failure_then_verified_retry(self):
        item = self.stage_first_trail_apks()
        self.verifier.side_effect = ValueError("signer certificate mismatch")
        with self.assertRaisesRegex(ValueError, "signer certificate mismatch"):
            self.publish(item, today=SATURDAY)
        self.verifier.assert_called_once_with(item, self.root, self.root / "sdk", CERTIFICATE)
        self.gh.release_call.assert_not_called()
        self.gh.call.assert_not_called()

        self.verifier.reset_mock(side_effect=True)
        self.publish(item, today=TODAY)
        self.verifier.assert_called_once_with(item, self.root, self.root / "sdk", CERTIFICATE)
        created = self.gh.release_call.call_args_list[0].args
        self.assertEqual(created[:2], ("create", item["tag"]))
        self.assertEqual(created[created.index("--target") + 1], item["sha"])
        manifest = self.captured["manifest"]
        self.assertEqual(manifest["sha"], item["sha"])
        self.assertEqual(manifest["source_kind"], item["source_kind"])
        self.assertNotIn("source_tag", manifest)
        self.assertIn("--prerelease=true", self.gh.release_call.call_args.args)
        self.assertIn("--latest=false", self.gh.release_call.call_args.args)

    def test_direct_first_trail_publish_rejects_forged_plans_before_staging(self):
        self.git.properties.return_value = ("1.0.0", 3)
        with patch.object(rc, "apk_assets", side_effect=AssertionError("forged plan reached APK staging")):
            for case, item in forged_first_trail_plans().items():
                with self.subTest(case=case), self.assertRaises(rc.ReleaseError):
                    self.publish(item)
        self.gh.release_call.assert_not_called()
        self.gh.call.assert_not_called()

    def test_direct_first_trail_publish_rechecks_for_another_trail(self):
        item = self.stage_first_trail_apks()
        other = plan("trail", FRIDAY, source_tag="foxfire")
        self.gh.manifest.side_effect = lambda entry: public_manifest(other)
        for draft in (True, False):
            self.gh.releases.return_value = [release(other, draft=draft)]
            with self.subTest(draft=draft), self.assertRaises(rc.ReleaseError):
                self.publish(item)
            self.gh.release_call.assert_not_called()
            self.gh.call.assert_not_called()

    def test_direct_publish_wrong_signer_prevents_any_mutation(self):
        self.verifier.side_effect = ValueError("signer certificate mismatch")
        with self.assertRaisesRegex(ValueError, "signer certificate"):
            self.publish()
        self.verifier.assert_called_once_with(self.item, self.root, self.root / "sdk", CERTIFICATE)
        self.gh.release_call.assert_not_called()

    def test_missing_or_empty_mapping_prevents_any_mutation(self):
        for exists in (False, True):
            self.mapping.unlink(missing_ok=True)
            if exists:
                self.mapping.touch()
            with self.subTest(exists=exists), self.assertRaises(rc.ReleaseError):
                self.publish()
            self.gh.release_call.assert_not_called()

    def test_sdk_defaults_to_android_home(self):
        with patch.dict(os.environ, {"ANDROID_HOME": str(self.root / "sdk")}):
            rc.publish(self.item, self.root, self.git, self.gh, TODAY,
                       mapping=self.mapping, expected_cert_sha256=CERTIFICATE)
        self.verifier.assert_called_once_with(self.item, self.root, self.root / "sdk", CERTIFICATE)

    def test_trail_requires_exact_source_and_week(self):
        source = plan(day=THURSDAY)
        item = plan("trail", FRIDAY, source_tag=source["tag"])
        git, gh = fake_services([source])
        rc.verify_trail_lineage(item, gh.releases(), git, gh, TODAY)
        with self.assertRaisesRegex(rc.ReleaseError, "lineage mismatch"):
            rc.verify_trail_lineage(dict(item, sha=OTHER_SHA), gh.releases(), git, gh, TODAY)

    def test_saved_trail_rechecks_source_window_even_with_matching_sha(self):
        for end_day, source_day in ((FRIDAY, date(2026, 11, 26)), (FRIDAY, SATURDAY),
                                    (SUNDAY, date(2026, 11, 29)), (SUNDAY, TODAY)):
            with self.subTest(end_day=end_day, source_day=source_day):
                item = plan("trail", end_day, source_tag="foxfire")
                git, gh = fake_services([plan(day=source_day)])
                with self.assertRaisesRegex(rc.ReleaseError, "outside"):
                    rc.resume(item, git, gh, TODAY + timedelta(days=1))

    def test_hearth_frozen_source_publishes_after_master_advances(self):
        item = plan("hearth", TODAY)
        for abi in rc.ABIS:
            (self.root / rc.apk_name(self.item, abi)).rename(self.root / rc.apk_name(item, abi))
        self.git.head.return_value = OTHER_SHA
        self.publish(item, today=TODAY + timedelta(days=1))
        self.assertIn(SHA, self.gh.release_call.call_args_list[0].args)
        self.git.ancestor.assert_called_with(SHA)

    def test_skip_plan_requires_no_external_calls(self):
        self.publish(rc.build_plan("foxfire", SATURDAY))
        self.git.check.assert_not_called()
        self.gh.releases.assert_not_called()
        self.verifier.assert_not_called()

    def test_cli_requires_mapping_and_certificate_and_forwards_sdk(self):
        saved = self.root / "plan.json"
        saved.write_text(json.dumps(self.item), encoding="utf-8")
        base = ["publish", "--plan", str(saved), "--apk-dir", str(self.root)]
        for extra in ([], ["--mapping", str(self.mapping)], ["--expected-cert-sha256", CERTIFICATE]):
            with self.subTest(extra=extra), contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                rc.main(base + extra)
        args = base + ["--mapping", str(self.mapping), "--expected-cert-sha256", CERTIFICATE,
                       "--sdk", str(self.root / "sdk")]
        with patch.object(rc, "Git", return_value=self.git), patch.object(rc, "GitHub", return_value=self.gh), \
                patch.object(rc, "publish") as publish:
            self.assertEqual(rc.main(args), 0)
        publish.assert_called_once_with(self.item, self.root, self.git, self.gh,
                                        mapping=self.mapping, expected_cert_sha256=CERTIFICATE,
                                        sdk=self.root / "sdk")


class HistoryIntegrityTests(unittest.TestCase):
    def test_public_missing_manifest_cannot_hide_newer_version(self):
        git, gh = fake_services([plan()])
        gh.manifest.side_effect = None
        gh.manifest.return_value = None
        with self.assertRaisesRegex(rc.ReleaseError, "no manifest"):
            rc.prepare("foxfire", SATURDAY.isoformat(), None, git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_public_float_version_code_is_rejected(self):
        git, gh = fake_services([plan()])
        gh.manifest.side_effect = None
        gh.manifest.return_value = dict(public_manifest(plan()), version_code=float(plan()["version_code"]))
        with self.assertRaisesRegex(rc.ReleaseError, "version_code"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_trail_downloads_only_the_published_rolling_manifest(self):
        source = plan(day=THURSDAY, sha=OTHER_SHA)
        others = [plan("trail", day=date(2026, 11, 22)), plan("hearth", TODAY)]
        git, gh = fake_services([*others, source])
        git.daily_source.side_effect = lambda day: OTHER_SHA if day == THURSDAY else SHA
        selected = rc.trail_source(FRIDAY, gh.releases(), git, gh, TODAY)
        self.assertEqual(selected["sha"], OTHER_SHA)
        self.assertEqual(selected["tag"], "foxfire")
        self.assertEqual({call.args[0]["tag_name"] for call in gh.manifest.call_args_list},
                         {source["tag"]})

    def test_monotonic_downloads_only_same_channel_manifests(self):
        entries = [plan(day=SATURDAY), plan("hearth", TODAY), plan("trail", SUNDAY)]
        git, gh = fake_services(entries)
        rc.monotonic(plan(), gh.releases(), gh)
        self.assertEqual([call.args[0]["tag_name"] for call in gh.manifest.call_args_list], [entries[0]["tag"]])

    def test_mapping_record_shape_hash_size_and_name_are_checked(self):
        for key, value in (("name", "wrong.txt"), ("sha256", "not-a-hash"),
                           ("size", 0), ("size", True), ("size", "64"), ("size", 65)):
            git, gh = fake_services([plan()])
            manifest = public_manifest(plan())
            manifest["mapping"][key] = value
            gh.manifest.side_effect = None
            gh.manifest.return_value = manifest
            with self.subTest(key=key, value=value), self.assertRaises(rc.ReleaseError):
                rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_only_upload_commands_get_longer_bounded_timeout(self):
        result = subprocess.CompletedProcess([], 0, stdout="done", stderr="")
        with patch.object(rc.subprocess, "run", return_value=result) as run:
            rc.run_command(["gh", "release", "upload", "v0.1.0", "mapping.txt"])
            self.assertEqual(run.call_args.kwargs["timeout"], rc.UPLOAD_TIMEOUT)
            rc.run_command(["gh", "release", "download", "v0.1.0"])
            self.assertEqual(run.call_args.kwargs["timeout"], rc.COMMAND_TIMEOUT)
            run.side_effect = subprocess.TimeoutExpired("gh", rc.UPLOAD_TIMEOUT)
            with self.assertRaisesRegex(rc.ReleaseError, "could not complete"):
                rc.run_command(["gh", "release", "upload", "v0.1.0", "mapping.txt"])


class RollingUpdateTests(unittest.TestCase):
    """Stateful fixtures: the single rolling Foxfire release updated in place."""

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.item = plan()
        self.git = Mock(spec=rc.Git)
        self.room_versions = {}
        fake_room_schemas(self.git, self.room_versions)
        self.room_refs = {}
        self.git.room_schema_refs.side_effect = lambda: dict(self.room_refs)
        self.git.properties.return_value = (BASE, 3)
        self.git.show.return_value = "## 修复\n- 已修复的问题"
        self.git.commit_day.side_effect = lambda sha: SUNDAY
        self.git.daily_source.return_value = SHA
        self.git.daily_source.side_effect = lambda day: self.sources.get(day.isoformat(), self.git.daily_source.return_value)
        self.sources = {}
        self.tags = {}
        self.git.tag_sha.side_effect = lambda tag: self.tags.get(tag)
        self.manifests = {}
        self.rolling = None
        self.captured = {}
        self.gh = Mock(spec=rc.GitHub)
        self.gh.repo = "owner/repo"
        self.gh.releases.side_effect = self.fetch_releases
        self.gh.manifest.side_effect = self.fetch_manifest
        self.gh.release_call.side_effect = self.mutate_release
        self.gh.call.side_effect = self.mutate_api
        verifier = patch.object(rc, "verify_apks")
        self.verifier = verifier.start()
        self.addCleanup(verifier.stop)
        self.mapping = self.root / rc.MAPPING
        self.mapping.write_bytes(b"top.example.Model -> a:\n" * 5000)
        for abi in rc.ABIS:
            (self.root / rc.apk_name(self.item, abi)).write_bytes(b"APK fixture " + abi.encode())

    def fetch_releases(self):
        return [self.rolling] if self.rolling else []

    def fetch_manifest(self, entry):
        return self.manifests.get(entry["tag_name"])

    def mutate_release(self, operation, tag, *args):
        if operation == "create":
            self.rolling = dict(tag_name=tag, draft=True, prerelease=True,
                                target_commitish=args[args.index("--target") + 1], assets=[])
        elif operation == "upload":
            files = [Path(arg) for arg in args if not arg.startswith("--")]
            self.rolling["assets"] = [dict(name=f.name, size=f.stat().st_size, state="uploaded")
                                      for f in files]
            manifest_path = next(f for f in files if f.name == rc.MANIFEST)
            self.captured["manifest"] = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.manifests[tag] = self.captured["manifest"]
        elif operation == "delete-asset":
            self.rolling["assets"] = [a for a in self.rolling["assets"] if a["name"] != args[0]]
        elif "--notes-file" in args:
            self.captured["notes"] = Path(args[args.index("--notes-file") + 1]).read_text(encoding="utf-8")
        elif "--draft=true" in args:
            self.rolling["draft"] = True
        elif "--draft=false" in args:
            self.rolling["draft"] = False
            self.rolling["prerelease"] = "--prerelease=true" in args
            self.tags.setdefault(tag, self.rolling["target_commitish"])

    def mutate_api(self, *args):
        self.assertEqual(args[:2], ("api", "-X"))
        fields = {}
        for flag, field in zip(args[4::2], args[5::2], strict=True):
            key, value = field.split("=", 1)
            self.assertIn(flag, ("-f", "-F"))
            fields[key] = value
        sha = fields["sha"]
        ref = fields.get("ref", args[3])
        match = rc.room_schema.TAG_PATTERN.fullmatch(ref.rsplit("/", 1)[-1])
        if match:
            self.room_refs[int(match[1])] = sha
        else:
            self.tags[rc.FOXFIRE_TAG] = sha
        return ""

    def publish_rolling(self, item):
        self.sources[item["date"]] = item["sha"]
        self.manifests[item["tag"]] = public_manifest(item)
        self.rolling = release(item)
        self.tags[item["tag"]] = item["sha"]

    def publish(self, item=None):
        rc.publish(item or self.item, self.root, self.git, self.gh, TODAY,
                   mapping=self.mapping, expected_cert_sha256=CERTIFICATE, sdk=self.root / "sdk")

    def operations(self):
        return [call.args[0] for call in self.gh.release_call.call_args_list]

    def test_registration_failure_after_promotion_is_repaired_without_rebuilding(self):
        self.room_versions[SHA] = 8
        self.gh.call.side_effect = rc.ReleaseError("tag write failed")
        with self.assertRaisesRegex(rc.ReleaseError, "tag write failed"):
            self.publish()
        self.assertFalse(self.rolling["draft"])
        self.assertEqual(self.captured["manifest"]["room_schema"]["version"], 8)
        self.assertEqual(self.room_refs, {})

        resumed = rc.resume(self.item, self.git, self.gh, TODAY)
        self.assertFalse(resumed["publish"])
        self.gh.call.side_effect = self.mutate_api
        self.gh.release_call.reset_mock()
        self.verifier.reset_mock()
        rc.publish(resumed, self.root / "no-apks", self.git, self.gh, TODAY)
        self.assertEqual(self.room_refs, {8: SHA})
        self.verifier.assert_not_called()
        self.gh.release_call.assert_not_called()

    def test_old_public_foxfire_is_registered_before_it_is_hidden(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        self.room_versions.update({OTHER_SHA: 8, SHA: 9})
        self.publish_rolling(old)
        self.publish()

        self.assertEqual(self.room_refs, {8: OTHER_SHA, 9: SHA})
        events = self.gh.mock_calls
        previous_registration = next(i for i, call in enumerate(events) if "ref=refs/tags/room-schema-v8" in call.args)
        hide = next(i for i, call in enumerate(events) if "--draft=true" in call.args)
        promotion = next(i for i, call in enumerate(events) if "--draft=false" in call.args)
        new_registration = next(i for i, call in enumerate(events) if "ref=refs/tags/room-schema-v9" in call.args)
        self.assertLess(previous_registration, hide)
        self.assertLess(promotion, new_registration)

    def test_old_registered_foxfire_with_missing_apk_can_be_replaced(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        self.room_versions.update({OTHER_SHA: 8, SHA: 9})
        self.room_refs[8] = OTHER_SHA
        self.publish_rolling(old)
        self.rolling["assets"].pop(0)
        self.publish()
        self.assertFalse(self.rolling["draft"])
        self.assertEqual(self.room_refs, {8: OTHER_SHA, 9: SHA})
        self.assertEqual(len(self.rolling["assets"]), 6)

    def test_old_public_foxfire_remains_visible_when_registration_fails(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        self.room_versions.update({OTHER_SHA: 8, SHA: 9})
        self.publish_rolling(old)
        self.gh.call.side_effect = rc.ReleaseError("tag write failed")
        with self.assertRaisesRegex(rc.ReleaseError, "tag write failed"):
            self.publish()
        self.assertFalse(self.rolling["draft"])
        self.assertEqual(self.tags[rc.FOXFIRE_TAG], OTHER_SHA)
        self.gh.release_call.assert_not_called()
        self.verifier.assert_not_called()

    def test_draft_does_not_establish_a_published_schema(self):
        rc.protect_rolling_room_schema({"draft": True}, self.git, self.gh, {})
        self.gh.manifest.assert_not_called()
        self.gh.call.assert_not_called()

    def test_current_rolling_release_publishes_nothing(self):
        self.publish_rolling(self.item)
        self.publish()
        self.gh.release_call.assert_not_called()
        self.gh.call.assert_not_called()
        self.verifier.assert_not_called()

    def test_first_create_drafts_uploads_validates_and_promotes_without_tag_moves(self):
        self.publish()
        calls = [call.args for call in self.gh.release_call.call_args_list]
        self.assertEqual([call[0] for call in calls], ["create", "upload", "edit"])
        self.assertEqual(calls[0][1], rc.FOXFIRE_TAG)
        self.assertIn("--draft", calls[0])
        self.assertEqual(calls[0][calls[0].index("--target") + 1], SHA)
        self.assertEqual(calls[0][calls[0].index("--title") + 1], rc.FOXFIRE_TITLE)
        self.gh.call.assert_not_called()
        self.assertFalse(self.rolling["draft"])
        self.assertTrue(self.rolling["prerelease"])
        self.assertEqual(self.tags[rc.FOXFIRE_TAG], SHA)
        self.assertEqual(len(self.rolling["assets"]), 6)

    def test_new_day_update_hides_moves_tag_and_replaces_assets_in_order(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        self.publish_rolling(old)
        self.publish()
        calls = [call.args for call in self.gh.release_call.call_args_list]
        self.assertEqual(calls[0], ("edit", rc.FOXFIRE_TAG, "--draft=true"))
        self.assertEqual(self.gh.call.call_args_list[0].args,
                         ("api", "-X", "PATCH", "repos/owner/repo/git/refs/tags/foxfire",
                          "-f", f"sha={SHA}", "-F", "force=true"))
        self.assertEqual(calls[1][:4], ("edit", rc.FOXFIRE_TAG, "--title", rc.FOXFIRE_TITLE))
        self.assertEqual(calls[1][4], "--notes-file")
        deletes = [call for call in calls if call[0] == "delete-asset"]
        self.assertEqual([call[2] for call in deletes], [rc.apk_name(old, abi) for abi in rc.ABIS])
        upload = next(call for call in calls if call[0] == "upload")
        self.assertEqual(len([arg for arg in upload[2:] if not arg.startswith("--")]), 6)
        self.assertIn("--clobber", upload)
        self.assertEqual(calls[-1], ("edit", rc.FOXFIRE_TAG, "--draft=false",
                                     "--prerelease=true", "--latest=false"))
        self.assertEqual(self.operations(),
                         ["edit", "edit", "delete-asset", "delete-asset", "delete-asset",
                          "upload", "edit"])
        self.assertGreaterEqual(self.gh.releases.call_count, 2)
        self.assertFalse(self.rolling["draft"])
        self.assertTrue(self.rolling["prerelease"])
        self.assertEqual(self.tags[rc.FOXFIRE_TAG], SHA)
        self.assertEqual({asset["name"] for asset in self.rolling["assets"]},
                         rc.expected_asset_names(self.item))
        self.assertEqual(self.captured["manifest"]["tag"], rc.FOXFIRE_TAG)
        self.assertEqual(self.captured["manifest"]["sha"], SHA)
        self.assertIn("渠道：foxfire", self.captured["notes"])
        self.assertIn(SHA, self.captured["notes"])
        self.verifier.assert_called_once_with(self.item, self.root, self.root / "sdk", CERTIFICATE)

    def test_mid_update_draft_retry_completes_the_same_day(self):
        old = plan(day=SATURDAY, sha=OTHER_SHA)
        self.rolling = release(old, draft=True)
        self.tags[rc.FOXFIRE_TAG] = SHA
        self.publish()
        self.assertEqual(self.operations(),
                         ["edit", "edit", "delete-asset", "delete-asset", "delete-asset",
                          "upload", "edit"])
        self.assertEqual(self.gh.call.call_args_list[0].args[1:3], ("-X", "PATCH"))
        self.assertEqual(self.tags[rc.FOXFIRE_TAG], SHA)
        self.assertFalse(self.rolling["draft"])
        self.assertEqual({asset["name"] for asset in self.rolling["assets"]},
                         rc.expected_asset_names(self.item))

    def test_partial_first_create_retry_creates_the_missing_tag(self):
        self.rolling = dict(tag_name=rc.FOXFIRE_TAG, draft=True, prerelease=True,
                            target_commitish=SHA,
                            assets=[dict(name=rc.MANIFEST, size=10, state="uploaded")])
        self.publish()
        self.assertEqual(self.gh.call.call_args_list[0].args,
                         ("api", "-X", "POST", "repos/owner/repo/git/refs",
                          "-f", "ref=refs/tags/foxfire", "-f", f"sha={SHA}"))
        self.assertEqual(self.operations(), ["edit", "edit", "upload", "edit"])
        self.assertEqual(self.tags[rc.FOXFIRE_TAG], SHA)
        self.assertFalse(self.rolling["draft"])
        self.assertEqual(len(self.rolling["assets"]), 6)

    def test_backfill_update_is_rejected_before_any_mutation(self):
        self.publish_rolling(plan())
        backfill = plan(day=SATURDAY, sha=OTHER_SHA)
        self.git.commit_day.side_effect = lambda sha: SATURDAY if sha == OTHER_SHA else SUNDAY
        self.git.daily_source.side_effect = lambda day: OTHER_SHA if day == SATURDAY else SHA
        with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
            self.publish(backfill)
        self.gh.release_call.assert_not_called()
        self.gh.call.assert_not_called()
        self.verifier.assert_not_called()


if __name__ == "__main__":
    unittest.main()

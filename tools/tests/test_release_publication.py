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
    BASE, OTHER_SHA, SATURDAY, SHA, SUNDAY, TODAY,
    fake_services, plan, public_manifest, release,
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
        if "--draft=false" in args:
            self.git.tag_sha.side_effect = None
            self.git.tag_sha.return_value = self.captured["manifest"]["sha"]

    def publish(self, item=None, directory=None, today=TODAY):
        rc.publish(item or self.item, directory or self.root, self.git, self.gh, today,
                   mapping=self.mapping, expected_cert_sha256=CERTIFICATE, sdk=self.root / "sdk")

    def assert_not_promoted(self):
        self.assertFalse(any("--draft=false" in call.args for call in self.gh.release_call.call_args_list))

    def manifest_adapter(self, text):
        def download(args):
            (Path(args[args.index("--dir") + 1]) / rc.MANIFEST).write_text(text, encoding="utf-8")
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
                         ["edit", "upload", "edit"])

    def test_incomplete_draft_manifest_retries_through_actual_adapter(self):
        for state, size, text in (("starter", 0, ""), ("uploaded", 0, ""),
                                  ("uploaded", 10, '{"sha":')):
            with self.subTest(state=state, size=size):
                self.gh.release_call.reset_mock()
                self.git.tag_sha.side_effect = None
                self.git.tag_sha.return_value = None
                adapter = self.manifest_adapter(text)
                self.gh.manifest.side_effect = adapter.manifest
                assets = [dict(name=rc.MANIFEST, size=size, state=state)]
                self.gh.releases.return_value = [release(self.item, draft=True, assets=assets)]
                restored = rc.resume(self.item, self.git, self.gh, TODAY)
                self.publish(restored)
                self.assertEqual([call.args[0] for call in self.gh.release_call.call_args_list],
                                 ["edit", "upload", "edit"])
                self.assertEqual(len(self.gh.releases.return_value[0]["assets"]), 6)
                if state == "starter" or size == 0:
                    adapter.runner.assert_not_called()

    def test_valid_incompatible_draft_manifest_is_not_discarded(self):
        adapter = self.manifest_adapter(json.dumps(dict(self.item, sha=OTHER_SHA)))
        self.gh.manifest.side_effect = adapter.manifest
        self.gh.releases.return_value = [release(self.item, draft=True)]
        with self.assertRaisesRegex(rc.ReleaseError, "metadata conflict"):
            self.publish()
        self.gh.release_call.assert_not_called()

    def test_draft_with_extra_or_duplicate_asset_rejected_before_mutation(self):
        for name in ("unverified.apk", rc.MAPPING):
            entry = release(self.item, draft=True)
            entry["assets"].append(dict(name=name, size=10, state="uploaded"))
            self.gh.releases.return_value = [entry]
            with self.subTest(name=name), self.assertRaisesRegex(rc.ReleaseError, "unexpected assets"):
                self.publish()
            self.gh.release_call.assert_not_called()
        self.verifier.assert_not_called()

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
        source = plan()
        item = plan(channel="trail", source_tag=source["tag"])
        git, gh = fake_services([source])
        rc.verify_trail_lineage(item, gh.releases(), git, gh, TODAY)
        with self.assertRaisesRegex(rc.ReleaseError, "lineage mismatch"):
            rc.verify_trail_lineage(dict(item, sha=OTHER_SHA), gh.releases(), git, gh, TODAY)
        with self.assertRaisesRegex(rc.ReleaseError, "outside"):
            rc.verify_trail_lineage(dict(item, date="2026-12-13"), gh.releases(), git, gh, TODAY)

    def test_hearth_frozen_source_publishes_after_master_advances(self):
        item = plan("hearth", TODAY)
        for abi in rc.ABIS:
            (self.root / rc.apk_name(self.item, abi)).rename(self.root / rc.apk_name(item, abi))
        self.git.head.return_value = OTHER_SHA
        self.publish(item, today=TODAY + timedelta(days=1))
        self.assertIn(SHA, self.gh.release_call.call_args_list[0].args)
        self.git.ancestor.assert_called_with(SHA)

    def test_skip_plan_requires_no_external_calls(self):
        self.publish(dict(self.item, publish=False))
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
        with self.assertRaisesRegex(rc.ReleaseError, "integer"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_trail_filters_historical_tags_before_download(self):
        source = plan()
        entries = [plan(day=date(2026, 11, 1) + timedelta(days=n)) for n in range(29)]
        git, gh = fake_services([*entries, source, plan("hearth", TODAY)])
        selected = rc.trail_source(SUNDAY, gh.releases(), git, gh, TODAY)
        self.assertEqual(selected["sha"], source["sha"])
        self.assertEqual({call.args[0]["tag_name"] for call in gh.manifest.call_args_list}, {source["tag"]})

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


if __name__ == "__main__":
    unittest.main()

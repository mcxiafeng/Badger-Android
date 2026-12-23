"""Regression tests for release selection and the draft-to-published boundary."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from datetime import date, datetime, timedelta
from unittest.mock import Mock, patch

from tools import release_channels as rc
SHA = "a" * 40
OTHER_SHA = "b" * 40
TODAY = date(2026, 12, 7)  # Monday
SUNDAY = date(2026, 12, 6)
SATURDAY = date(2026, 12, 5)
FRIDAY = date(2026, 12, 4)
THURSDAY = date(2026, 12, 3)
BASE = "0.1.0"
FIRST_TRAIL_SHA = "fcdf1a3d6aa94eea00a590109fcf78b93db84ca5"
FIRST_TRAIL_SOURCE = "first-trail-master"


def plan(channel="foxfire", day=SUNDAY, sha=SHA, source_tag=None):
    return rc.build_plan(channel, day, sha, BASE, source_tag=source_tag)


def first_trail_plan(channel="trail", day=SATURDAY):
    return dict(rc.build_plan(channel, day, FIRST_TRAIL_SHA, "1.0.0"), source_kind=FIRST_TRAIL_SOURCE)


def forged_first_trail_plans():
    item = first_trail_plan()
    return {
        "different commit": dict(item, sha=OTHER_SHA),
        "different period": first_trail_plan(day=FRIDAY),
        "different channel": first_trail_plan(channel="hearth"),
        "missing source kind": {key: value for key, value in item.items() if key != "source_kind"},
        "unknown source kind": dict(item, source_kind="master"),
        "conflicting sources": dict(item, source_tag="foxfire"),
    }


def public_manifest(item):
    records = [dict(name=rc.apk_name(item, abi), abi=abi, size=42,
                    sha256=hashlib.sha256(abi.encode()).hexdigest()) for abi in rc.ABIS]
    mapping = dict(name=rc.MAPPING, size=64, sha256=hashlib.sha256(b"mapping").hexdigest())
    return dict(item, apks=records, mapping=mapping)


def release(item, draft=False, prerelease=True, **extra):
    records = public_manifest(item)["apks"]
    assets = [dict(name=record["name"], size=record["size"]) for record in records]
    assets.extend([dict(name=rc.MANIFEST, size=1024), dict(name=rc.CHECKSUMS, size=300),
                   dict(name=rc.MAPPING, size=public_manifest(item)["mapping"]["size"])])
    for asset in assets:
        asset["state"] = "uploaded"
    result = dict(tag_name=item["tag"], draft=draft, prerelease=prerelease,
                  target_commitish=item["sha"], assets=assets)
    result.update(extra)
    return result


def fake_room_schemas(git, version_by_sha=None):
    versions = version_by_sha if version_by_sha is not None else {}

    def show(sha, path):
        if path == rc.room_schema.DATABASE:
            version = versions.get(sha, 3 if sha == rc.room_schema.BOOTSTRAP[3] else 7)
            return f"@Database(\n    version = {version},\n)"
        if rc.room_schema.SCHEMA_PATH.fullmatch(path):
            version = int(Path(path).stem)
            return json.dumps({"database": {"version": version, "identityHash": f"hash{version}",
                                            "entities": [{"tableName": "contacts"}]}})
        return git.show.return_value

    git.show.side_effect = show
    git.room_schema_refs.return_value = {}


def fake_services(manifests=()):
    git = Mock(spec=rc.Git)
    fake_room_schemas(git)
    git.head.return_value = SHA
    git.daily_source.return_value = SHA
    git.properties.return_value = (BASE, 3)
    sha_days = {item["sha"]: date.fromisoformat(item["date"]) for item in manifests}
    git.commit_day.side_effect = lambda sha: sha_days.get(sha, SUNDAY)
    entries = [release(item) for item in manifests]
    by_tag = {}
    for item in manifests:
        assert item["tag"] not in by_tag, f"Fixture tag collision: {item['tag']}"
        by_tag[item["tag"]] = public_manifest(item)
    git.tag_sha.side_effect = lambda tag: by_tag.get(tag, {}).get("sha")
    gh = Mock(spec=rc.GitHub)
    gh.repo = "owner/repo"
    gh.releases.return_value = entries
    gh.manifest.side_effect = lambda entry: by_tag.get(entry["tag_name"])
    return git, gh


class DateAndVersionTests(unittest.TestCase):
    def test_defaults_and_year_rollover(self):
        self.assertEqual(rc.selected_date("trail", today=date(2027, 1, 1)), date(2026, 12, 25))
        self.assertEqual(rc.selected_date("trail", today=date(2027, 1, 2)), date(2027, 1, 1))
        self.assertEqual(rc.selected_date("hearth", today=TODAY), TODAY)
        with self.assertRaisesRegex(rc.ReleaseError, "explicit date"):
            rc.selected_date("foxfire", today=TODAY)

    def test_incomplete_future_and_non_friday_rejected(self):
        cases = [("foxfire", "2026-12-07"), ("foxfire", "2026-12-08"),
                 ("trail", "2026-12-11"), ("trail", "2026-12-05"),
                 ("hearth", "2026-12-08")]
        for channel, supplied in cases:
            with self.subTest(channel=channel, supplied=supplied), self.assertRaises(rc.ReleaseError):
                rc.selected_date(channel, supplied, TODAY)

    def test_malformed_dates_and_versions(self):
        for value in ("2026-2-03", "2026-02-30", "20261206", "2026-12-06Z", "", None):
            with self.subTest(date=value), self.assertRaises(rc.ReleaseError):
                rc.parse_date(value)
        for value in ("v1.2.3", "01.2.3", "1.2", "1.2.3-beta.1", "1.2.3+meta", "1.2.3\n", None):
            with self.subTest(version=value), self.assertRaises(rc.ReleaseError):
                rc.version(value)

    def test_codes_stable_ordered_and_bounded(self):
        codes = [rc.distribution_code(SUNDAY, channel) for channel in rc.CHANNELS]
        self.assertEqual(codes, [202612061, 202612062, 202612063])
        self.assertGreater(rc.distribution_code(TODAY, "foxfire"), codes[-1])
        self.assertEqual(rc.distribution_code(SUNDAY, "foxfire", codes[0] - 1), codes[0])
        for floor in (2, True, codes[0], codes[0] + 1, rc.MAX_CODE + 1):
            with self.subTest(floor=floor), self.assertRaises(rc.ReleaseError):
                rc.distribution_code(SUNDAY, "foxfire", floor)

    def test_properties_reject_old_scheme_and_malformed_floor(self):
        valid = "# comment\nVERSION_NAME=0.1.0\nVERSION_CODE_FLOOR=3\n"
        self.assertEqual(rc.source_properties(valid), (BASE, 3))
        invalid = [valid + "ALPHA_SEQUENCE=0\n", valid + "BETA_SEQUENCE=0\n",
                   valid + "VERSION_NAME=0.2.0", valid.replace("FLOOR=3", "FLOOR=0"),
                   valid.replace("FLOOR=3", "FLOOR=3.0"), valid.replace("NAME=0.1.0", "NAME=0.1"),
                   valid.replace("VERSION_CODE_FLOOR", "VERSION_CODE"),
                   valid.replace("FLOOR=3", "FLOOR=+3"), valid.replace("FLOOR=3", "FLOOR=03"),
                   valid + "VERSION_CODE=3\n", valid + "UNKNOWN=1\n"]
        for text in invalid:
            with self.subTest(properties=text), self.assertRaises(rc.ReleaseError):
                rc.source_properties(text)


class GitHistoryTests(unittest.TestCase):
    """Use actual Git timestamps, merges and tags, not only mocks of the selection."""
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = Path(self.directory.name)
        self.cmd("init", "--initial-branch=master")
        self.cmd("config", "user.name", "Release Tests")
        self.cmd("config", "user.email", "release-tests@example.invalid")
        self.git = rc.Git(runner=lambda args: self.cmd(*args[1:]))

    def cmd(self, *args, env=None):
        result = subprocess.run(["git", "-C", str(self.root), *args], capture_output=True,
                                text=True, encoding="utf-8", env=env, check=True)
        return result.stdout.strip()

    def commit(self, timestamp, message="commit"):
        env = dict(os.environ, GIT_AUTHOR_DATE=timestamp, GIT_COMMITTER_DATE=timestamp)
        self.cmd("commit", "--allow-empty", "-m", message, env=env)
        sha = self.cmd("rev-parse", "HEAD")
        self.cmd("update-ref", "refs/remotes/origin/master", sha)
        return sha

    def test_midnight_is_exclusive_and_empty_day_skips(self):
        before = self.commit("2026-12-05T23:59:59+08:00")
        start = self.commit("2026-12-06T00:00:00+08:00")
        selected = self.commit("2026-12-06T23:59:59+08:00")
        self.commit("2026-12-07T00:00:00+08:00")
        self.assertEqual(self.git.daily_source(SUNDAY), selected)
        self.assertNotEqual(start, before)
        self.assertIsNone(self.git.daily_source(date(2026, 12, 4)))
        self.assertIsNone(self.git.daily_source(date(2026, 12, 8)))

    def test_first_parent_ignores_side_branch_commit(self):
        root = self.commit("2026-12-05T12:00:00+08:00")
        self.cmd("checkout", "-b", "topic")
        side = self.commit("2026-12-06T23:00:00+08:00")
        self.cmd("checkout", "master")
        main = self.commit("2026-12-06T10:00:00+08:00")
        env = dict(os.environ, GIT_AUTHOR_DATE="2026-12-07T01:00:00+08:00",
                   GIT_COMMITTER_DATE="2026-12-07T01:00:00+08:00")
        self.cmd("merge", "--no-ff", "topic", "-m", "merge", env=env)
        self.cmd("update-ref", "refs/remotes/origin/master", "HEAD")
        self.assertEqual(self.git.daily_source(SUNDAY), main)
        self.assertNotIn(main, (root, side))

    def test_nonmonotonic_timestamps_follow_first_parent_order(self):
        self.commit("2026-12-06T22:00:00+08:00")
        later_in_history = self.commit("2026-12-06T08:00:00+08:00")
        self.assertEqual(self.git.daily_source(SUNDAY), later_in_history)
        self.commit("2026-12-05T23:00:00+08:00")
        self.assertEqual(self.git.daily_source(SUNDAY), later_in_history)

    def test_annotated_and_lightweight_remote_tags_resolve(self):
        sha = self.commit("2026-12-06T08:00:00+08:00")
        self.cmd("remote", "add", "origin", str(self.root))
        self.cmd("tag", "v0.1.0")
        self.cmd("tag", "-a", "v0.2.0", "-m", "annotated")
        self.assertEqual(self.git.tag_sha("v0.1.0"), sha)
        self.assertEqual(self.git.tag_sha("v0.2.0"), sha)
        self.assertIsNone(self.git.tag_sha("v0.3.0"))
        with self.assertRaises(rc.ReleaseError):
            self.git.tag_sha("--upload-pack=evil")


class PrepareTests(unittest.TestCase):
    def test_empty_day_has_explicit_skip_shape(self):
        git, gh = fake_services()
        git.daily_source.return_value = None
        item = rc.prepare("foxfire", SUNDAY.isoformat(), None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertIsNone(item["sha"])
        self.assertIsNone(item["tag"])
        self.assertEqual(item["date"], SUNDAY.isoformat())
        self.assertEqual(item["gradle_task"], "assembleFoxfire")
        git.properties.assert_not_called()

    def test_foxfire_uses_source_properties_and_rejects_mismatched_version(self):
        git, gh = fake_services()
        git.properties.return_value = ("0.2.0", 3)
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertEqual(item["version_name"], "0.2.0-foxfire.20261206")
        with self.assertRaisesRegex(rc.ReleaseError, "Requested version"):
            rc.prepare("foxfire", None, "0.1.0", git, gh, TODAY)

    def test_hearth_requires_matching_manual_version(self):
        git, gh = fake_services()
        with self.assertRaisesRegex(rc.ReleaseError, "requires --version"):
            rc.prepare("hearth", None, None, git, gh, TODAY)
        item = rc.prepare("hearth", None, BASE, git, gh, TODAY)
        self.assertEqual(item["tag"], "v0.1.0")
        self.assertEqual(item["variant"], "hearth")
        self.assertEqual(item["gradle_task"], "assembleHearth")
        self.assertEqual(item["version_code"], 202612073)
        git.daily_source.assert_not_called()

    def test_new_trail_requires_a_completed_friday(self):
        git, gh = fake_services()
        for supplied, today in ((SUNDAY, TODAY), (FRIDAY, FRIDAY)):
            with self.subTest(supplied=supplied, today=today), self.assertRaises(rc.ReleaseError):
                rc.prepare("trail", supplied.isoformat(), None, git, gh, today)
        earlier_friday = date(2026, 11, 27)
        item = rc.prepare("trail", earlier_friday.isoformat(), None, git, gh, TODAY)
        self.assertEqual(item["date"], earlier_friday.isoformat())

    def test_trail_selects_the_rolling_manifest_source_at_both_week_boundaries(self):
        for source_day in (date(2026, 11, 28), FRIDAY):
            with self.subTest(source_day=source_day):
                rolling = plan(day=source_day, sha=OTHER_SHA)
                git, gh = fake_services([rolling])
                git.daily_source.return_value = OTHER_SHA
                item = rc.prepare("trail", None, None, git, gh, TODAY)
                self.assertEqual(item["date"], FRIDAY.isoformat())
                self.assertEqual(item["sha"], OTHER_SHA)
                self.assertEqual(item["source_tag"], "foxfire")
                self.assertEqual(item["version_code"], 202612042)
                self.assertTrue(item["publish"])

    def test_trail_skips_a_hidden_rolling_draft_without_fetching_its_manifest(self):
        git, gh = fake_services()
        gh.releases.return_value = [release(plan(), draft=True)]
        item = rc.prepare("trail", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertIsNone(item["sha"])
        self.assertNotIn("source_tag", item)
        gh.manifest.assert_not_called()

    def test_trail_skips_when_the_rolling_release_is_not_a_prerelease(self):
        git, gh = fake_services()
        gh.releases.return_value = [release(plan(), prerelease=False)]
        item = rc.prepare("trail", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertIsNone(item["sha"])
        gh.manifest.assert_not_called()

    def test_trail_source_skips_when_the_rolling_manifest_is_older_than_the_week(self):
        rolling = plan(day=date(2026, 11, 26))
        git, gh = fake_services([rolling])
        item = rc.prepare("trail", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertIsNone(item["sha"])
        self.assertNotIn("source_tag", item)

    def test_trail_rejects_rolling_source_dated_after_the_selected_friday(self):
        rolling = plan(day=SATURDAY)
        git, gh = fake_services([rolling])
        with self.assertRaisesRegex(rc.ReleaseError, "newer"):
            rc.prepare("trail", None, None, git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_trail_missing_rolling_manifest_neither_skips_nor_mutates(self):
        git, gh = fake_services([plan()])
        gh.manifest.side_effect = None
        gh.manifest.return_value = None
        with self.assertRaisesRegex(rc.ReleaseError, "has no manifest"):
            rc.prepare("trail", None, None, git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_trail_rejects_lineage_metadata_and_tag_mismatches(self):
        for field, value in (("sha", OTHER_SHA), ("version_name", "0.2.0-foxfire.20261203"),
                             ("channel", "trail"), ("version_code", 202612032)):
            with self.subTest(field=field):
                source = plan(day=THURSDAY)
                git, gh = fake_services([source])
                bad = dict(public_manifest(source), **{field: value})
                gh.manifest.side_effect = None
                gh.manifest.return_value = bad
                with self.assertRaises(rc.ReleaseError):
                    rc.prepare("trail", None, None, git, gh, TODAY)
        git, gh = fake_services([plan(day=THURSDAY)])
        git.tag_sha.side_effect = None
        git.tag_sha.return_value = OTHER_SHA
        with self.assertRaisesRegex(rc.ReleaseError, "Tag SHA"):
            rc.prepare("trail", None, None, git, gh, TODAY)

    def test_ancestry_failure_prevents_release(self):
        git, gh = fake_services([plan(day=THURSDAY)])
        git.ancestor.side_effect = rc.ReleaseError("not ancestor")
        with self.assertRaisesRegex(rc.ReleaseError, "not ancestor"):
            rc.prepare("trail", None, None, git, gh, TODAY)

    def test_exact_published_release_is_idempotent_even_after_newer_release(self):
        source = plan()
        newer = plan(channel="hearth", day=TODAY, sha=OTHER_SHA)
        git, gh = fake_services([source, newer])
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertEqual(item["sha"], SHA)

    def test_same_day_new_head_advances_build_ordinal(self):
        git, gh = fake_services([plan()])
        gh.manifest.side_effect = None
        gh.manifest.return_value = dict(plan(), sha=OTHER_SHA)
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertTrue(item["publish"])
        self.assertEqual(item["version_code"], 202612062)
        self.assertEqual(item["version_name"], "0.1.0-foxfire.20261206.2")
        gh.release_call.assert_not_called()

    def test_matching_draft_retry_and_mismatched_target_rejection(self):
        git, gh = fake_services()
        item = plan()
        draft = release(item, draft=True)
        gh.releases.return_value = [draft]
        gh.manifest.side_effect = None
        gh.manifest.return_value = None
        self.assertTrue(rc.prepare("foxfire", None, None, git, gh, TODAY)["publish"])
        draft["target_commitish"] = "master"
        with self.assertRaisesRegex(rc.ReleaseError, "exact source SHA"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_conflicting_orphan_tag_rejected(self):
        git, gh = fake_services()
        git.tag_sha.side_effect = None
        git.tag_sha.return_value = OTHER_SHA
        with self.assertRaisesRegex(rc.ReleaseError, "Tag SHA"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_newer_hearth_does_not_block_independent_foxfire_app(self):
        git, gh = fake_services([plan(channel="hearth", day=TODAY, sha=OTHER_SHA)])
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertTrue(item["publish"])
        self.assertEqual(item["version_code"], 202612061)

    def test_older_period_same_channel_is_rejected(self):
        git, gh = fake_services([plan()])
        with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
            rc.prepare("foxfire", SATURDAY.isoformat(), None, git, gh, TODAY)

    def test_later_date_cannot_lower_same_channel_base_version(self):
        git, gh = fake_services([plan(day=SATURDAY)])
        git.head.return_value = OTHER_SHA
        git.properties.return_value = ("0.0.1", 3)
        with self.assertRaisesRegex(rc.ReleaseError, "Semantic version rollback"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_semantic_versions_use_numeric_components(self):
        old = rc.build_plan("foxfire", SATURDAY, SHA, "0.9.0")
        git, gh = fake_services([old])
        git.head.return_value = OTHER_SHA
        git.properties.return_value = ("0.10.0", 3)
        self.assertTrue(rc.prepare("foxfire", None, None, git, gh, TODAY)["publish"])

    def test_published_version_suffix_must_match_channel_and_date(self):
        for value in ("0.1.0-trail.20261205", "0.1.0-foxfire.20261206", "0.1.0"):
            git, gh = fake_services([plan(day=SATURDAY)])
            git.head.return_value = OTHER_SHA
            gh.manifest.side_effect = None
            gh.manifest.return_value = dict(public_manifest(plan(day=SATURDAY)), version_name=value)
            with self.subTest(version_name=value), self.assertRaisesRegex(rc.ReleaseError, "suffix"):
                rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_same_day_second_hearth_version_is_rejected(self):
        git, gh = fake_services([plan(channel="hearth", day=TODAY)])
        git.properties.return_value = ("0.2.0", 3)
        with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
            rc.prepare("hearth", None, "0.2.0", git, gh, TODAY)


class FirstTrailTests(unittest.TestCase):
    def setUp(self):
        self.git, self.gh = fake_services()
        self.git.head.return_value = OTHER_SHA
        self.git.properties.return_value = ("1.0.0", 3)

    def prepare_first(self, channel="trail", supplied_date=None, requested_version=None):
        return rc.prepare(channel, supplied_date, requested_version, self.git, self.gh,
                          today=SATURDAY, first_trail=True)

    def test_opt_in_selects_authorized_saturday_without_foxfire(self):
        ordinary = rc.prepare("trail", None, None, self.git, self.gh, today=SATURDAY)
        self.assertFalse(ordinary["publish"])
        self.assertEqual(ordinary["date"], FRIDAY.isoformat())
        self.assertNotIn("source_kind", ordinary)

        item = self.prepare_first()
        self.assertEqual(item, first_trail_plan())
        self.assertEqual(item["version_code"], 202612052)
        self.assertNotIn("source_tag", item)
        self.git.ancestor.assert_any_call(FIRST_TRAIL_SHA)

    def test_rejects_other_channels_and_explicit_inputs_even_when_values_match(self):
        for channel, day, version in (("foxfire", None, None), ("hearth", None, "1.0.0"),
                                      ("trail", SATURDAY.isoformat(), None),
                                      ("trail", FRIDAY.isoformat(), None), ("trail", None, "1.0.0")):
            with self.subTest(channel=channel, day=day, version=version), self.assertRaises(rc.ReleaseError):
                self.prepare_first(channel, day, version)

    def test_other_trail_blocks_prepare_and_resume_even_when_older(self):
        other = plan("trail", FRIDAY, source_tag="foxfire")
        for draft in (False, True):
            self.gh.releases.return_value = [release(other, draft=draft)]
            self.gh.manifest.side_effect = lambda entry: public_manifest(other)
            self.git.tag_sha.side_effect = lambda tag: other["sha"] if tag == other["tag"] else None
            with self.subTest(draft=draft, entry="prepare"), self.assertRaises(rc.ReleaseError):
                self.prepare_first()
            with self.subTest(draft=draft, entry="resume"), self.assertRaises(rc.ReleaseError):
                rc.resume(first_trail_plan(), self.git, self.gh, TODAY)

    def test_matching_draft_resumes_and_matching_public_release_skips_after_master_moves(self):
        item = first_trail_plan()
        self.assertEqual(rc.validate_metadata(public_manifest(item), self.git, TODAY), item)
        self.gh.manifest.side_effect = lambda entry: public_manifest(item)
        for draft in (True, False):
            with self.subTest(draft=draft):
                self.gh.releases.return_value = [release(item, draft=draft)]
                self.git.tag_sha.side_effect = None
                self.git.tag_sha.return_value = None if draft else FIRST_TRAIL_SHA
                self.assertEqual(rc.resume(item, self.git, self.gh, TODAY), dict(item, publish=draft))
        self.gh.release_call.assert_not_called()

    def test_metadata_and_resume_reject_forged_saved_plans(self):
        for case, item in forged_first_trail_plans().items():
            with self.subTest(case=case, entry="validate_metadata"), self.assertRaises(rc.ReleaseError):
                rc.validate_metadata(public_manifest(item), self.git, TODAY)
            with self.subTest(case=case, entry="resume"), self.assertRaises(rc.ReleaseError):
                rc.resume(item, self.git, self.gh, TODAY)

    def test_matching_remote_tag_cannot_hide_forged_manifest_source(self):
        item = first_trail_plan()
        self.git.tag_sha.side_effect = None
        self.git.tag_sha.return_value = FIRST_TRAIL_SHA
        self.gh.manifest.side_effect = None
        manifest = public_manifest(item)
        del manifest["source_kind"]
        self.gh.manifest.return_value = manifest
        for draft in (True, False):
            self.gh.releases.return_value = [release(item, draft=draft)]
            with self.subTest(draft=draft), self.assertRaises(rc.ReleaseError):
                rc.resume(item, self.git, self.gh, TODAY)


class PublicReleaseIntegrityTests(unittest.TestCase):
    def test_current_rolling_release_requires_no_release_calls(self):
        git, gh = fake_services([plan()])
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        gh.release_call.assert_not_called()
        gh.call.assert_not_called()

    def test_same_day_incomplete_assets_fail_closed_without_mutation(self):
        for missing_index in range(len(release(plan())["assets"])):
            git, gh = fake_services([plan()])
            gh.releases.return_value[0]["assets"].pop(missing_index)
            with self.subTest(asset_index=missing_index), self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
                rc.publish(plan(), "does-not-exist", git, gh, TODAY)
            gh.release_call.assert_not_called()
            gh.call.assert_not_called()

    def test_trail_never_selects_a_source_missing_an_abi(self):
        git, gh = fake_services([plan(day=THURSDAY)])
        gh.releases.return_value[0]["assets"].pop(0)
        with self.assertRaisesRegex(rc.ReleaseError, "incomplete"):
            rc.prepare("trail", None, None, git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_missing_or_duplicate_manifest_abi_records_rejected(self):
        for mutation in (lambda records: records.pop(),
                         lambda records: records.__setitem__(1, dict(records[0]))):
            git, gh = fake_services([plan()])
            manifest = public_manifest(plan())
            mutation(manifest["apks"])
            gh.manifest.side_effect = None
            gh.manifest.return_value = manifest
            with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
                rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_manifest_record_name_hash_and_size_are_validated(self):
        invalid = [("name", "../untrusted.apk"), ("abi", "universal"),
                   ("sha256", "g" * 64), ("sha256", "a" * 63),
                   ("size", 0), ("size", -1), ("size", True), ("size", "42"), ("size", 43)]
        for key, value in invalid:
            source = plan(day=THURSDAY)
            git, gh = fake_services([source])
            manifest = public_manifest(source)
            manifest["apks"][0][key] = value
            gh.manifest.side_effect = None
            gh.manifest.return_value = manifest
            with self.subTest(field=key, value=value), self.assertRaises(rc.ReleaseError):
                rc.prepare("trail", None, None, git, gh, TODAY)

    def test_asset_sizes_and_upload_states_fail_closed_on_the_same_day(self):
        cases = ((0, "size", 41), (0, "size", True), (0, "size", None),
                 (3, "size", 0), (4, "size", "300"), (0, "state", "starter"))
        for index, field, value in cases:
            git, gh = fake_services([plan()])
            gh.releases.return_value[0]["assets"][index][field] = value
            with self.subTest(asset=index, field=field, value=value), \
                    self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
                rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_missing_downloadable_manifest_prevents_published_skip(self):
        git, gh = fake_services([plan()])
        gh.manifest.side_effect = None
        gh.manifest.return_value = None
        with self.assertRaisesRegex(rc.ReleaseError, "no manifest"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_partial_draft_assets_remain_retryable(self):
        git, gh = fake_services([plan()])
        entry = gh.releases.return_value[0]
        entry["draft"] = True
        entry["assets"] = [dict(name=rc.MANIFEST, size=1024)]
        self.assertTrue(rc.prepare("foxfire", None, None, git, gh, TODAY)["publish"])


class RollingReleaseTests(unittest.TestCase):
    """The single rolling Foxfire release: fixed tag, daily in-place updates."""

    def test_same_day_rolling_release_skips_without_mutations(self):
        git, gh = fake_services([plan()])
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertFalse(item["publish"])
        self.assertEqual(item["tag"], "foxfire")
        gh.release_call.assert_not_called()
        gh.call.assert_not_called()

    def test_new_day_rolling_release_becomes_an_update_target(self):
        git, gh = fake_services([plan(day=SATURDAY)])
        git.head.return_value = OTHER_SHA
        item = rc.prepare("foxfire", None, None, git, gh, TODAY)
        self.assertTrue(item["publish"])
        self.assertEqual(item["tag"], "foxfire")
        self.assertEqual(item["version_name"], "0.1.0-foxfire.20261206")
        self.assertEqual(item["version_code"], 202612061)
        gh.release_call.assert_not_called()

    def test_older_rolling_date_is_rejected_as_backfill(self):
        git, gh = fake_services([plan()])
        with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
            rc.prepare("foxfire", SATURDAY.isoformat(), None, git, gh, TODAY)

    def test_current_rolling_release_with_wrong_prerelease_flag_fails_closed(self):
        git, gh = fake_services([plan()])
        entry = release(plan(), prerelease=False)
        gh.releases.return_value = [entry]
        with self.assertRaisesRegex(rc.ReleaseError, "prerelease flag"):
            rc.verify_release(plan(), entry, git, gh)
        gh.release_call.assert_not_called()

    def test_rolling_semantic_base_rollback_is_rejected(self):
        git, gh = fake_services([plan(day=SATURDAY)])
        git.head.return_value = OTHER_SHA
        git.properties.return_value = ("0.0.1", 3)
        with self.assertRaisesRegex(rc.ReleaseError, "Semantic version rollback"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)

    def test_same_day_ordinal_resumes_after_interruption(self):
        published = dict(plan(day=SUNDAY), sha=OTHER_SHA, version_code=202612062,
                         version_name="0.1.0-foxfire.20261206.2")
        git, gh = fake_services([published])
        git.daily_source.return_value = OTHER_SHA
        resumed = rc.resume(dict(published), git, gh, TODAY)
        self.assertFalse(resumed["publish"])
        gh.release_call.assert_not_called()

    def test_same_day_ordinal_overflow_fails_closed(self):
        saturated = dict(plan(day=SUNDAY), version_code=202612069,
                         version_name="0.1.0-foxfire.20261206.9")
        git, gh = fake_services([saturated])
        git.head.return_value = OTHER_SHA
        with self.assertRaisesRegex(rc.ReleaseError, "ordinal"):
            rc.prepare("foxfire", None, None, git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_tag_grammar_rolls_foxfire_and_keeps_immutable_forms(self):
        for tag in (rc.FOXFIRE_TAG, "v0.1.0", "v1.2.3-trail.20261206"):
            with self.subTest(tag=tag):
                self.assertTrue(rc.TAG_RE.fullmatch(tag))
        legacy = ("v0.1.0-foxfire.20261206", "v0.1.0-trail.20261", "foxfire-1",
                  "v0.1.0-hearth", "", "foxfirev0.1.0")
        for tag in legacy:
            with self.subTest(tag=tag):
                self.assertIsNone(rc.TAG_RE.fullmatch(tag))
        self.assertEqual(rc.tag_channel("foxfire"), "foxfire")
        self.assertEqual(rc.tag_channel("v0.1.0"), "hearth")
        self.assertEqual(rc.tag_channel("v1.2.3-trail.20261206"), "trail")
        self.assertIsNone(rc.tag_channel("v0.1.0-foxfire.20261206"))

    def test_trail_and_hearth_drafts_keep_strict_asset_validation(self):
        for item in (plan("trail", source_tag="foxfire"), plan("hearth", TODAY)):
            git, gh = fake_services()
            draft = release(item, draft=True)
            draft["assets"].append(dict(name="unverified.apk", size=10, state="uploaded"))
            with self.subTest(channel=item["channel"]):
                with self.assertRaisesRegex(rc.ReleaseError, "unexpected assets"):
                    rc.verify_release(item, draft, git, gh)
                gh.release_call.assert_not_called()

    def test_trail_and_hearth_published_conflicts_fail_closed(self):
        for item in (plan("trail", source_tag="foxfire"), plan("hearth", TODAY)):
            git, gh = fake_services([item])
            gh.manifest.side_effect = None
            gh.manifest.return_value = dict(public_manifest(item), sha=OTHER_SHA)
            entry = release(item, prerelease=(item["channel"] != "hearth"))
            with self.subTest(channel=item["channel"]):
                with self.assertRaisesRegex(rc.ReleaseError, "metadata conflict"):
                    rc.verify_release(item, entry, git, gh)
                gh.release_call.assert_not_called()


class ResumeTests(unittest.TestCase):
    def test_hearth_retains_original_period_and_sha_after_master_advances(self):
        item = plan("hearth", TODAY)
        git, gh = fake_services()
        git.head.return_value = OTHER_SHA
        resumed = rc.resume(item, git, gh, TODAY + timedelta(days=1))
        self.assertEqual(resumed, item)
        git.ancestor.assert_called_with(SHA)
        gh.release_call.assert_not_called()

    def test_trail_retains_original_rolling_source_when_master_advances(self):
        first_source_day = date(2026, 11, 28)
        original = plan(day=first_source_day, sha=OTHER_SHA)
        item = plan("trail", FRIDAY, sha=OTHER_SHA, source_tag="foxfire")
        git, gh = fake_services([original])
        git.daily_source.side_effect = lambda day: OTHER_SHA if day == first_source_day else SHA
        with patch.object(rc, "trail_source", side_effect=AssertionError("must not reselect")):
            self.assertEqual(rc.resume(item, git, gh, TODAY + timedelta(days=1)), item)
        gh.release_call.assert_not_called()

    def test_legacy_sunday_manifest_and_saved_plans(self):
        item = plan("trail", SUNDAY, source_tag="foxfire")
        git, gh = fake_services([plan(day=date(2026, 11, 30))])  # Monday of the legacy week
        self.assertEqual(rc.validate_metadata(public_manifest(item), git, TODAY), item)
        self.assertEqual(rc.resume(item, git, gh, TODAY), item)
        skipped = rc.build_plan("trail", SUNDAY)
        self.assertEqual(rc.resume(skipped, git, gh, TODAY), skipped)
        gh.release_call.assert_not_called()

    def test_saved_trail_still_requires_a_completed_friday_or_legacy_sunday(self):
        git, gh = fake_services()
        for period, today in ((SATURDAY, TODAY), (SUNDAY, SUNDAY), (FRIDAY, FRIDAY)):
            with self.subTest(period=period, today=today):
                item = plan("trail", period, source_tag="foxfire")
                with self.assertRaises(rc.ReleaseError):
                    rc.validate_metadata(public_manifest(item), git, today)
                with self.assertRaises(rc.ReleaseError):
                    rc.resume(rc.build_plan("trail", period), git, gh, today)

    def test_trail_retry_fails_once_the_rolling_release_moves_on(self):
        item = plan("trail", FRIDAY, sha=OTHER_SHA, source_tag="foxfire")
        moved = plan(day=TODAY)
        git, gh = fake_services([moved])
        with self.assertRaisesRegex(rc.ReleaseError, "lineage mismatch"):
            rc.resume(item, git, gh, TODAY + timedelta(days=1))

    def test_resume_published_plan_validates_assets_and_skips(self):
        git, gh = fake_services([plan()])
        resumed = rc.resume(plan(), git, gh, TODAY)
        self.assertFalse(resumed["publish"])
        gh.releases.return_value[0]["assets"].pop()
        with self.assertRaisesRegex(rc.ReleaseError, "Backfill"):
            rc.resume(plan(), git, gh, TODAY)
        gh.release_call.assert_not_called()

    def test_no_source_skip_is_preserved_without_reselecting(self):
        item = rc.build_plan("foxfire", SUNDAY)
        git, gh = fake_services()
        self.assertEqual(rc.resume(item, git, gh, TODAY), item)
        git.check.assert_not_called()
        gh.releases.assert_not_called()
        for changes in ({"publish": True}, {"tag": "v0.1.0"}, {"version_code": 3}):
            with self.subTest(changes=changes), self.assertRaises(rc.ReleaseError):
                rc.resume(dict(item, **changes), git, gh, TODAY)


class AdapterAndGuardTests(unittest.TestCase):
    @patch.dict(os.environ, {"GH_TOKEN": "test-only", "GH_REPO": "owner/repo",
                             "GITHUB_REPOSITORY": "owner/repo"})
    def test_api_pagination_and_manifest_download_use_fixed_arguments(self):
        item = plan()
        entry = release(item)
        def runner(args):
            if args[1] == "api":
                return json.dumps([[entry], []])
            directory = Path(args[args.index("--dir") + 1])
            (directory / rc.MANIFEST).write_text(json.dumps(item), encoding="utf-8")
            return ""
        mocked = Mock(side_effect=runner)
        gh = rc.GitHub(runner=mocked)
        self.assertEqual(gh.releases(), [entry])
        self.assertEqual(gh.manifest(entry), item)
        self.assertEqual(gh.manifest(entry), item)  # download cached once
        self.assertEqual(mocked.call_count, 2)
        self.assertIn("--paginate", mocked.call_args_list[0].args[0])
        self.assertIn("--slurp", mocked.call_args_list[0].args[0])
        self.assertEqual(mocked.call_args_list[1].args[0][:4], ["gh", "release", "download", item["tag"]])

    def test_master_full_history_and_pull_request_guards(self):
        def runner(args):
            if args[1:] == ["rev-parse", "--show-prefix"]:
                return ""
            if args[1:] == ["branch", "--show-current"]:
                return "master"
            if "--is-shallow-repository" in args:
                return "false"
            return SHA
        git = rc.Git(runner=runner)
        with patch.dict(os.environ, {"GITHUB_REF": "refs/heads/master", "GITHUB_EVENT_NAME": "workflow_dispatch"}):
            git.check()
        for env in ({"GITHUB_REF": "refs/heads/topic"}, {"GITHUB_EVENT_NAME": "pull_request"},
                    {"GITHUB_EVENT_NAME": "pull_request_target"}):
            with patch.dict(os.environ, env), self.subTest(env=env), self.assertRaises(rc.ReleaseError):
                git.check()
        with self.assertRaisesRegex(rc.ReleaseError, "master checkout"):
            rc.Git(runner=lambda args: "" if "--show-prefix" in args else "topic").check()

    @patch.dict(os.environ, {"GH_TOKEN": "test-only", "GITHUB_REPOSITORY": "owner/repo"})
    def test_fork_repository_mismatch_rejected(self):
        with self.assertRaisesRegex(rc.ReleaseError, "workflow repository"):
            rc.GitHub(repo="fork/repo")

    def test_cli_writes_json_separately_from_diagnostics(self):
        git, gh = fake_services()
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "plan.json"
            with patch.object(rc, "Git", return_value=git), patch.object(rc, "GitHub", return_value=gh), \
                    patch.object(rc, "prepare", return_value=self.expected_plan()) as prepare_mock:
                status = rc.main(["prepare", "--channel", "foxfire", "--output", str(output)])
            self.assertEqual(status, 0)
            self.assertEqual(json.loads(output.read_text()), self.expected_plan())
            prepare_mock.assert_called_once()

    def test_cli_empty_workflow_inputs_use_defaults_but_hearth_needs_version(self):
        git, gh = fake_services()
        with tempfile.TemporaryDirectory() as directory:
            foxfire_output = Path(directory) / "foxfire.json"
            hearth_output = Path(directory) / "hearth.json"
            with patch.object(rc, "Git", return_value=git), patch.object(rc, "GitHub", return_value=gh):
                foxfire_status = rc.main(["prepare", "--channel", "foxfire", "--date", "",
                                          "--version", "", "--output", str(foxfire_output)])
                hearth_status = rc.main(["prepare", "--channel", "hearth", "--date", "",
                                         "--version", "", "--output", str(hearth_output)])
            self.assertEqual(foxfire_status, 0)
            self.assertEqual(json.loads(foxfire_output.read_text())["date"], SUNDAY.isoformat())
            self.assertEqual(hearth_status, 1)
            self.assertFalse(hearth_output.exists())

    def test_cli_as_of_freezes_default_period_and_rejects_future_baseline(self):
        git, gh = fake_services()
        today = datetime.now(rc.LOCAL_TZ).date()
        baseline = today - timedelta(days=1)
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "plan.json"
            with patch.object(rc, "Git", return_value=git), patch.object(rc, "GitHub", return_value=gh):
                args = ["prepare", "--channel", "foxfire", "--output", str(output), "--as-of"]
                self.assertEqual(rc.main(args + [baseline.isoformat()]), 0)
                self.assertEqual(json.loads(output.read_text())["date"], SUNDAY.isoformat())
                self.assertEqual(rc.main(args + [(today + timedelta(days=1)).isoformat()]), 1)

    def test_cli_resume_writes_original_plan_without_mutating_release(self):
        git, gh = fake_services()
        original = plan("hearth", datetime.now(rc.LOCAL_TZ).date() - timedelta(days=1))
        git.head.return_value = OTHER_SHA
        with tempfile.TemporaryDirectory() as directory:
            saved, output = Path(directory) / "saved.json", Path(directory) / "output.json"
            saved.write_text(json.dumps(original), encoding="utf-8")
            with patch.object(rc, "Git", return_value=git), patch.object(rc, "GitHub", return_value=gh):
                self.assertEqual(rc.main(["resume", "--plan", str(saved), "--output", str(output)]), 0)
            self.assertEqual(json.loads(output.read_text()), original)
        gh.release_call.assert_not_called()

    @staticmethod
    def expected_plan():
        return plan()


if __name__ == "__main__":
    unittest.main()

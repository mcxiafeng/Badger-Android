import json
from pathlib import Path
import tempfile
import unittest

from tools import release_channels as rc, room_schema
from tools.tests.test_release_channels import OTHER_SHA, SHA, fake_room_schemas, fake_services


class RoomSchemaTests(unittest.TestCase):
    def setUp(self):
        self.git, self.gh = fake_services()
        fake_room_schemas(self.git, {SHA: 8, OTHER_SHA: 8})

    def test_first_public_schema_is_registered_and_same_schema_keeps_first_source(self):
        refs = {}
        self.git.room_schema_refs.side_effect = lambda: dict(refs)

        def create(*args):
            self.assertEqual(args, ("api", "-X", "POST", "repos/owner/repo/git/refs", "-f", "ref",
                                    "refs/tags/room-schema-v8", "-f", "sha", SHA))
            refs[8] = SHA

        self.gh.call.side_effect = create
        rc.record_published_room_schema(room_schema.source_schema(self.git, SHA), self.git, self.gh)
        rc.record_published_room_schema(room_schema.source_schema(self.git, OTHER_SHA), self.git, self.gh)
        self.assertEqual(refs, {8: SHA})
        self.gh.call.assert_called_once()

    def test_retry_accepts_a_tag_created_before_the_request_failed(self):
        refs = {}
        self.git.room_schema_refs.side_effect = lambda: dict(refs)

        def lose_response(*_args):
            refs[8] = SHA
            raise rc.ReleaseError("lost response after tag creation")

        self.gh.call.side_effect = lose_response
        rc.record_published_room_schema(room_schema.source_schema(self.git, SHA), self.git, self.gh)
        self.assertEqual(refs, {8: SHA})

    def test_registration_rejects_same_version_with_different_export(self):
        self.git.room_schema_refs.return_value = {8: OTHER_SHA}
        changed = dict(room_schema.source_schema(self.git, SHA), sha256="0" * 64)
        with self.assertRaisesRegex(room_schema.RoomSchemaError, "v8 differs"):
            rc.record_published_room_schema(changed, self.git, self.gh)
        self.gh.call.assert_not_called()

    def test_registration_rejects_a_tag_pointing_at_a_different_room_version(self):
        self.git.room_schema_refs.return_value = {9: SHA}
        with self.assertRaisesRegex(room_schema.RoomSchemaError, "v9 registration points to v8"):
            room_schema.published_schemas(self.git)

    def test_public_release_is_protected_before_registration_succeeds(self):
        self.git.tag_sha.side_effect = None
        self.git.tag_sha.return_value = SHA
        self.gh.manifest.side_effect = None
        self.gh.manifest.return_value = {"tag": "foxfire", "sha": SHA,
                                         "room_schema": room_schema.source_schema(self.git, SHA)}
        releases = [{"tag_name": "foxfire", "draft": False}]
        published = rc.visible_room_schemas(self.git, self.gh, releases)
        self.assertEqual(sorted(published), [3, 7, 8])
        self.assertEqual(published[8]["sha"], SHA)
        self.gh.call.assert_not_called()

    def test_registered_public_schema_does_not_need_its_old_assets_to_be_verified_again(self):
        self.git.tag_sha.side_effect = None
        self.git.tag_sha.return_value = SHA
        self.git.room_schema_refs.return_value = {8: SHA}
        releases = [{"tag_name": "foxfire", "draft": False, "assets": []}]
        self.assertIn(8, rc.visible_room_schemas(self.git, self.gh, releases))
        self.gh.manifest.assert_not_called()

    def test_report_only_includes_intermediate_steps_still_registered(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.write_worktree(root, "MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8")
            report = room_schema.check_worktree(self.git, root)
            self.assertEqual(report, {"current_version": 8, "published_versions": [3, 7],
                                      "intermediate_versions": [4, 5, 6]})
            self.write_worktree(root, "MIGRATION_2_3, MIGRATION_3_7, MIGRATION_7_8")
            self.assertEqual(room_schema.check_worktree(self.git, root)["intermediate_versions"], [])

    def test_pr_rejects_changes_to_published_schema_even_after_room_version_increases(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            self.write_worktree(root, "MIGRATION_3_7, MIGRATION_7_8")
            path = root / room_schema.SCHEMA_DIR / "7.json"
            changed = json.loads(path.read_text(encoding="utf-8"))
            changed["database"]["identityHash"] = "changed"
            path.write_text(json.dumps(changed), encoding="utf-8")
            with self.assertRaisesRegex(room_schema.RoomSchemaError, "v7 differs"):
                room_schema.check_worktree(self.git, root)

    def test_build_that_regenerates_a_schema_export_is_rejected(self):
        self.git.call.return_value = f" M {room_schema.SCHEMA_DIR}/8.json"
        with self.assertRaisesRegex(room_schema.RoomSchemaError, "build changed Room schema exports"):
            room_schema.verify_built_exports(self.git, Path("source"))
        self.git.call.assert_called_once_with("-C", "source", "status", "--porcelain", "--untracked-files=all",
                                              "--", room_schema.SCHEMA_DIR)

    def write_worktree(self, root, steps):
        database = root / room_schema.DATABASE
        database.parent.mkdir(parents=True, exist_ok=True)
        database.write_text(f"@Database(\n  version = 8,\n)\naddMigrations({steps})\n", encoding="utf-8")
        schema_dir = root / room_schema.SCHEMA_DIR
        schema_dir.mkdir(parents=True, exist_ok=True)
        for version in (3, 7, 8):
            filename = f"{version}.json"
            source = room_schema.BOOTSTRAP.get(version, SHA)
            text = self.git.show(source, f"{room_schema.SCHEMA_DIR}/{filename}")
            (schema_dir / filename).write_text(text, encoding="utf-8")

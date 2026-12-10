"""Room schema evidence shared by the release workflow and the PR check."""
from __future__ import annotations

import hashlib
import json
from pathlib import Path
import re

DATABASE = "app/src/main/kotlin/top/mcxiafeng/badger/data/AppDatabase.kt"
SCHEMA_DIR = "app/schemas/top.mcxiafeng.badger.data.AppDatabase"
TAG_PREFIX = "room-schema-v"
TAG_PATTERN = re.compile(r"room-schema-v([1-9][0-9]*)")
SCHEMA_PATH = re.compile(re.escape(SCHEMA_DIR) + r"/[1-9][0-9]*\.json")

# The designated historical Beta source and the first publicly distributed v7 Foxfire.
BASELINE_FILE = Path(__file__).resolve().parent.parent / "app/src/test/resources/account/published-room-baselines.json"
BOOTSTRAP = {int(version): sha for version, sha in json.loads(BASELINE_FILE.read_text(encoding="utf-8")).items()}


class RoomSchemaError(ValueError):
    pass


def database_version(source):
    database = re.search(r"@Database\((.*?)^\)", source, re.MULTILINE | re.DOTALL)
    version = re.search(r"\bversion\s*=\s*([1-9][0-9]*)\s*,?\s*$", database[1], re.MULTILINE) if database else None
    if version is None:
        raise RoomSchemaError("Cannot read the AppDatabase Room version")
    return int(version[1])


def schema_digest(read, version):
    path = f"{SCHEMA_DIR}/{version}.json"
    schema = json.loads(read(path))
    database = schema.get("database") if isinstance(schema, dict) else None
    if (not isinstance(database, dict) or type(database.get("version")) is not int
            or database["version"] != version or not database.get("identityHash")
            or not isinstance(database.get("entities"), list) or not database["entities"]):
        raise RoomSchemaError(f"Invalid Room v{version} schema export: {path}")
    canonical = json.dumps(schema, ensure_ascii=False, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def source_schema(git, sha):
    def read(path):
        return git.show(sha, path)

    version = database_version(read(DATABASE))
    return {"version": version, "sha": sha, "sha256": schema_digest(read, version)}


def match_schema(schema, published):
    known = published.get(schema["version"])
    if known is not None and known["sha256"] != schema["sha256"]:
        raise RoomSchemaError(f"Room v{schema['version']} differs from its published schema")
    return known is not None


def published_schemas(git):
    records = {}
    for refs in (BOOTSTRAP, git.room_schema_refs()):
        for version, sha in refs.items():
            schema = source_schema(git, sha)
            if schema["version"] != version:
                raise RoomSchemaError(f"Room v{version} registration points to v{schema['version']} at {sha}")
            if not match_schema(schema, records):
                records[version] = schema
    return records


def intermediate_versions(source, protected, current):
    # The app and backup share this registration. The Android tests open real old databases.
    registration = re.search(r"\baddMigrations\(([^()]+)\)", source)
    if registration is None:
        raise RoomSchemaError("Cannot read the production Room migration registration")
    steps = [step.strip() for step in registration[1].split(",") if step.strip()]
    edges = [re.fullmatch(r"MIGRATION_([1-9][0-9]*)_([1-9][0-9]*)", step) for step in steps]
    if not edges or any(edge is None for edge in edges):
        raise RoomSchemaError("Expected named migrations in the production Room registration")
    endpoints = {int(version) for edge in edges for version in edge.groups()}
    return sorted(version for version in endpoints - protected if min(protected) < version < current)


def verify_built_exports(git, source):
    changes = git.call("-C", str(source), "status", "--porcelain", "--untracked-files=all", "--", SCHEMA_DIR)
    if changes:
        raise RoomSchemaError(f"The build changed Room schema exports from the selected commit: {changes}")


def check_worktree(git, root=Path("."), *, published=None):
    def read(path):
        return (root / path).read_text(encoding="utf-8")

    source = read(DATABASE)
    current = database_version(source)
    if published is None:
        published = published_schemas(git)
    if current < max(published):
        raise RoomSchemaError(f"Current Room v{current} is older than published v{max(published)}")
    schema_digest(read, current)
    for version in published:
        match_schema({"version": version, "sha256": schema_digest(read, version)}, published)
    protected = sorted(published)
    candidates = intermediate_versions(source, set(protected), current)
    return {"current_version": current, "published_versions": protected, "intermediate_versions": candidates}

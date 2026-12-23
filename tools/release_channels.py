#!/usr/bin/env python3
"""Prepare and publish master releases using Python stdlib, git and gh.

Foxfire is a single rolling prerelease under the fixed "foxfire" tag that is
updated in place every day; Trail and Hearth remain immutable per-version releases.
Run from the repository root with complete history and freshly fetched origin/master.
Workflows must serialize prepare/build/publish across all distribution channels.
Persist preparation plans per workflow run: resume preserves their source snapshot
and period even when master advances or a later source release becomes available.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
from datetime import date, datetime, time, timedelta, timezone

if __package__:
    from . import room_schema
    from .verify_release_apks import resolve_sdk, verify_apks
else:
    import room_schema
    from verify_release_apks import resolve_sdk, verify_apks

LOCAL_TZ = timezone(timedelta(hours=8))
MASTER = "origin/master"
MAX_CODE = 2_100_000_000
MIN_CODE = 3
COMMAND_TIMEOUT = 180
UPLOAD_TIMEOUT = 900
HASH_CHUNK_BYTES = 1024 * 1024
MANIFEST = "release-manifest.json"
MAPPING = "mapping.txt"
CHECKSUMS = "SHA256SUMS"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
CHANNELS = {
    "foxfire": (1, "assembleFoxfire", "foxfire"),
    "trail": (2, "assembleTrail", "trail"),
    "hearth": (3, "assembleHearth", "hearth"),
}
FOXFIRE_TAG = "foxfire"
FOXFIRE_TITLE = "Badger Foxfire"
FIRST_TRAIL_DATE = date(2026, 12, 5)
FIRST_TRAIL_SHA = "fcdf1a3d6aa94eea00a590109fcf78b93db84ca5"
FIRST_TRAIL_SOURCE_KIND = "first-trail-master"
METADATA = ("channel", "sha", "tag", "version_name", "version_code", "date",
            "source_tag", "source_kind", "gradle_task", "variant")
VERSION_RE = re.compile(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)")
SHA_RE = re.compile(r"[0-9a-f]{40}")
TAG_RE = re.compile(r"foxfire|v(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)(?:-trail\.[0-9]{8})?")


class ReleaseError(RuntimeError):
    """A validation or external command failure; no release may be promoted."""


def debug(message):
    print(f"[release_channels] {message}", flush=True)


def require(condition, message):
    if not condition:
        raise ReleaseError(message)


def version(value):
    require(isinstance(value, str) and VERSION_RE.fullmatch(value),
            f"Invalid base version: {value!r}; expected MAJOR.MINOR.PATCH")
    return value


def parse_date(value):
    require(isinstance(value, str) and re.fullmatch(r"[0-9]{4}-[0-9]{2}-[0-9]{2}", value),
            f"Invalid date: {value!r}; expected YYYY-MM-DD")
    try:
        return date.fromisoformat(value)
    except ValueError as exc:
        raise ReleaseError(f"Invalid calendar date: {value}") from exc


FRIDAY = 4
SUNDAY = 6


def selected_date(channel, supplied=None, today=None, *, saved=False):
    require(channel in CHANNELS, f"Unknown channel: {channel}")
    today = today or datetime.now(LOCAL_TZ).date()
    if supplied is not None:
        chosen = parse_date(supplied)
    elif channel == "hearth":
        chosen = today
    elif channel == "trail":
        yesterday = today - timedelta(days=1)
        chosen = yesterday - timedelta(days=(yesterday.weekday() - FRIDAY) % 7)
    else:
        raise ReleaseError("Foxfire date selection requires an explicit date")
    require(chosen <= today, "Future release dates are forbidden")
    if channel != "hearth":
        require(chosen < today, "Release period must be complete (not today)")
    if channel == "trail":
        require(chosen.weekday() == FRIDAY or (saved and chosen.weekday() == SUNDAY),
                "Trail date must be a completed Friday (Sunday allowed for historical plans)")
    return chosen


def distribution_code(day, channel, floor=MIN_CODE, build=0):
    require(channel in CHANNELS, f"Unknown channel: {channel}")
    require(type(floor) is int and MIN_CODE <= floor <= MAX_CODE, "Invalid VERSION_CODE_FLOOR")
    require(type(build) is int and 0 <= build <= 8, "Invalid same-day rebuild ordinal")
    code = int(day.strftime("%Y%m%d")) * 10 + CHANNELS[channel][0] + build
    require(floor < code <= MAX_CODE, f"Distribution code {code} must exceed {floor} and not exceed {MAX_CODE}")
    return code


def source_properties(text):
    props = {}
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith(("#", "!")):
            continue
        key, separator, value = line.partition("=")
        require(separator and key.strip() not in props, "Malformed or duplicate version property")
        props[key.strip()] = value.strip()
    require(set(props) == {"VERSION_NAME", "VERSION_CODE_FLOOR"},
            "Selected source must contain only VERSION_NAME and VERSION_CODE_FLOOR; old version fields are not supported")
    base = version(props.get("VERSION_NAME"))
    raw_code = props.get("VERSION_CODE_FLOOR", "")
    require(re.fullmatch(r"[1-9][0-9]*", raw_code), "Invalid VERSION_CODE_FLOOR property")
    floor = int(raw_code)
    require(MIN_CODE <= floor <= MAX_CODE, "VERSION_CODE_FLOOR is outside Android limits")
    return base, floor


def run_command(args):
    debug("Running " + " ".join(str(arg) for arg in args))
    timeout = UPLOAD_TIMEOUT if args[:3] == ["gh", "release", "upload"] else COMMAND_TIMEOUT
    try:
        result = subprocess.run(args, text=True, encoding="utf-8", capture_output=True,
                                timeout=timeout, check=False)
    except (OSError, subprocess.TimeoutExpired) as exc:
        raise ReleaseError(f"Command could not complete: {args[0]}: {exc}") from exc
    require(result.returncode == 0,
            f"Command failed ({result.returncode}): {' '.join(map(str, args))}\n{result.stderr.strip()}")
    return result.stdout.strip()


def load_json(text, description):
    try:
        return json.loads(text)
    except (ValueError, TypeError) as exc:
        raise ReleaseError(f"Invalid JSON in {description}") from exc


def write_json(path, data):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


class Git:
    def __init__(self, runner=run_command):
        self.runner = runner

    def call(self, *args):
        return self.runner(["git", *args])

    def check(self):
        require(self.call("rev-parse", "--show-prefix") == "", "Run from the repository root")
        require(self.call("branch", "--show-current") == "master", "Releases require a master checkout")
        require(os.environ.get("GITHUB_REF", "refs/heads/master") == "refs/heads/master",
                "Only the master workflow ref may release")
        require(os.environ.get("GITHUB_EVENT_NAME") not in ("pull_request", "pull_request_target"),
                "Pull request workflows cannot release")
        require(self.call("rev-parse", "--is-shallow-repository") == "false", "Full git history is required")
        self.head()

    def head(self):
        sha = self.call("rev-parse", "--verify", f"{MASTER}^{{commit}}")
        require(SHA_RE.fullmatch(sha), "Invalid origin/master SHA")
        return sha

    def ancestor(self, sha):
        require(isinstance(sha, str) and SHA_RE.fullmatch(sha), "Invalid source SHA")
        self.call("merge-base", "--is-ancestor", sha, MASTER)

    def show(self, sha, path):
        require(SHA_RE.fullmatch(sha), "Invalid source SHA")
        require(path in ("version.properties", "CHANGELOG.md", room_schema.DATABASE)
                or room_schema.SCHEMA_PATH.fullmatch(path), "Unsupported source file")
        return self.call("show", f"{sha}:{path}")

    def properties(self, sha):
        return source_properties(self.show(sha, "version.properties"))

    def daily_source(self, day):
        start = datetime.combine(day, time.min, LOCAL_TZ)
        end = start + timedelta(days=1)
        # Walk every first-parent commit: --since/--until can prune nonmonotonic dates.
        rows = self.call("log", "--first-parent", "--format=%H %ct", MASTER)
        for row in rows.splitlines():
            sha, timestamp = row.split()
            stamp = int(timestamp)
            if int(start.timestamp()) <= stamp < int(end.timestamp()):
                return sha
        return None

    def commit_day(self, sha):
        require(isinstance(sha, str) and SHA_RE.fullmatch(sha), "Invalid source SHA")
        stamp = int(self.call("log", "-1", "--format=%ct", f"{sha}^{{commit}}"))
        return datetime.fromtimestamp(stamp, LOCAL_TZ).date()

    def room_schema_refs(self):
        prefix = f"refs/tags/{room_schema.TAG_PREFIX}"
        rows = self.call("ls-remote", "--tags", "--refs", "origin", prefix + "*")
        refs = {}
        for row in rows.splitlines():
            sha, ref = row.split()
            match = room_schema.TAG_PATTERN.fullmatch(ref.removeprefix("refs/tags/"))
            require(match is not None and SHA_RE.fullmatch(sha), f"Invalid Room schema reference: {ref}")
            refs[int(match[1])] = sha
        return refs

    def tag_sha(self, tag):
        require(isinstance(tag, str) and TAG_RE.fullmatch(tag), f"Invalid release tag: {tag!r}")
        ref = f"refs/tags/{tag}"
        rows = self.call("ls-remote", "--tags", "origin", ref, ref + "^{}")
        refs = dict(reversed(row.split()) for row in rows.splitlines())
        return refs.get(ref + "^{}", refs.get(ref))


class GitHub:
    def __init__(self, repo=None, runner=run_command):
        self.repo = repo or os.environ.get("GH_REPO", "")
        require(re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", self.repo),
                "GH_REPO must be owner/repo")
        require(os.environ.get("GH_TOKEN"), "GH_TOKEN is required")
        require(os.environ.get("GITHUB_REPOSITORY", self.repo).lower() == self.repo.lower(),
                "GH_REPO must match the workflow repository")
        self.runner = runner
        self.manifests = {}

    def call(self, *args):
        return self.runner(["gh", *args])

    def releases(self):
        pages = load_json(self.call("api", "--paginate", "--slurp",
                                    f"repos/{self.repo}/releases"), "release list")
        require(isinstance(pages, list), "Release list must be an array")
        releases = []
        for page in pages:
            if isinstance(page, list):
                releases.extend(page)
            else:
                releases.append(page)
        require(all(isinstance(item, dict) for item in releases), "Malformed release list")
        return releases

    def manifest(self, release):
        tag = release.get("tag_name")
        require(isinstance(tag, str) and TAG_RE.fullmatch(tag), "Invalid manifest release tag")
        if tag in self.manifests:
            return self.manifests[tag]
        assets = release_assets(release)
        matches = [asset for asset in assets if asset.get("name") == MANIFEST]
        require(len(matches) <= 1, f"Duplicate manifests for {tag}")
        if not matches:
            debug(f"No manifest for {tag}")
            return None
        asset = matches[0]
        if release.get("draft") and (asset.get("state") != "uploaded" or asset.get("size") == 0):
            debug(f"Incomplete draft manifest for {tag}; rebuild from the saved plan")
            return None
        with tempfile.TemporaryDirectory(prefix="badger-manifest-") as directory:
            self.call("release", "download", tag, "--repo", self.repo,
                      "--pattern", MANIFEST, "--dir", directory)
            text = (Path(directory) / MANIFEST).read_text(encoding="utf-8")
        try:
            manifest = load_json(text, tag)
        except ReleaseError as exc:
            if not release.get("draft"):
                raise
            debug(f"Incomplete draft manifest for {tag}: {exc}; rebuild from the saved plan")
            return None
        require(isinstance(manifest, dict), f"Manifest must be an object: {tag}")
        self.manifests[tag] = manifest
        return manifest

    def release_call(self, operation, tag, *args):
        return self.call("release", operation, tag, "--repo", self.repo, *args)


def build_plan(channel, day, sha=None, base=None, floor=MIN_CODE, source_tag=None, *, first_trail=False, build=0):
    task, variant = CHANNELS[channel][1:]
    suffix = f".{build + 1}" if channel == "foxfire" and build else ""
    name = None if base is None else base if channel == "hearth" else f"{base}-{channel}.{day:%Y%m%d}{suffix}"
    tag = None if name is None else FOXFIRE_TAG if channel == "foxfire" else f"v{name}"
    plan = dict(publish=sha is not None, channel=channel, sha=sha,
                tag=tag, version_name=name,
                version_code=distribution_code(day, channel, floor, build), date=day.isoformat(),
                gradle_task=task, variant=variant)
    if first_trail:
        plan["source_kind"] = FIRST_TRAIL_SOURCE_KIND
    if source_tag is not None:
        plan["source_tag"] = source_tag
    return plan


def foxfire_plan_build(day, data):
    """Read the same-day rebuild ordinal from a saved plan without fetching releases."""
    base_code = int(day.strftime("%Y%m%d")) * 10 + CHANNELS["foxfire"][0]
    code = data.get("version_code")
    require(type(code) is int and base_code <= code <= base_code + 8,
            "Foxfire version_code is outside the same-day ordinal range")
    return code - base_code


def next_foxfire_build(day, sha, releases, gh):
    """Same-day foxfire re-publishes advance the version-code units digit past the channel digit.

    The rolling entry's manifest records the last publish for the day: replaying
    the same HEAD keeps its ordinal (idempotent), a newer same-day HEAD gets the
    next one, and any other date resets to the plain channel digit.
    """
    release = exact_release(releases, FOXFIRE_TAG)
    if release is None:
        return 0
    manifest = gh.manifest(release)
    if manifest is None:
        return 0
    if parse_date(manifest.get("date")) != day:
        return 0
    base_code = int(day.strftime("%Y%m%d")) * 10 + CHANNELS["foxfire"][0]
    code = manifest.get("version_code")
    require(type(code) is int and code >= base_code,
            "Rolling foxfire version_code predates the planned day")
    offset = code - base_code
    if manifest.get("sha") == sha:
        return offset
    return offset + 1


def same_metadata(actual, expected):
    require(isinstance(actual, dict), "Plan/manifest must be an object")
    require(type(actual.get("version_code")) is int, "version_code must be an integer")
    if expected.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
        require("source_tag" not in actual, "First Trail cannot have a source_tag")
    require(all(actual.get(key) == expected.get(key) for key in METADATA),
            f"Release metadata conflict for {expected.get('tag')}")


def validate_metadata(data, git, today=None, releases=None, gh=None):
    require(isinstance(data, dict), "Plan/manifest must be an object")
    channel = data.get("channel")
    require(isinstance(channel, str) and channel in CHANNELS, "Unknown manifest channel")
    sha = data.get("sha")
    first_trail = data.get("source_kind") == FIRST_TRAIL_SOURCE_KIND
    if first_trail:
        day = FIRST_TRAIL_DATE
        require(channel == "trail" and sha == FIRST_TRAIL_SHA and "source_tag" not in data,
                "First Trail requires the approved master SHA and no source_tag")
        require(day <= (today or datetime.now(LOCAL_TZ).date()), "Future release dates are forbidden")
    elif channel == "foxfire" and sha is not None:
        require(releases is not None and gh is not None, "Foxfire validation requires the release list")
        day = git.commit_day(sha)
    else:
        day = selected_date(channel, data.get("date"), today, saved=True)
    require(data.get("date") == day.isoformat(), "Manifest date must match the selected date")
    require(type(data.get("version_code")) is int, "version_code must be an integer")
    git.ancestor(sha)
    base, floor = git.properties(sha)
    source_tag = data.get("source_tag")
    if channel == "trail" and not first_trail:
        require(source_tag == FOXFIRE_TAG, "Trail requires the rolling foxfire source_tag")
    else:
        require(source_tag is None, "Unexpected source_tag")
    build = 0
    if channel == "foxfire" and not first_trail:
        require(git.daily_source(day) == sha, "Foxfire source is not the selected first-parent daily commit")
        rolling = exact_release(releases, FOXFIRE_TAG)
        if rolling is not None and rolling.get("draft"):
            # An in-progress draft keeps stale manifest data; the retry trusts
            # the saved plan's ordinal instead of fetching it.
            build = foxfire_plan_build(day, data)
        else:
            build = next_foxfire_build(day, sha, releases, gh)
    expected = build_plan(channel, day, sha, base, floor, source_tag, first_trail=first_trail, build=build)
    same_metadata(data, expected)
    return expected


def exact_release(releases, tag):
    matches = [item for item in releases if item.get("tag_name") == tag]
    require(len(matches) <= 1, f"Multiple releases use {tag}")
    return matches[0] if matches else None


def apk_name(plan, abi):
    return f"Badger-{plan['version_name']}-{plan['version_code']}-{plan['channel']}-{abi}.apk"


def validate_file_record(record):
    require(isinstance(record, dict), "Manifest file record must be an object")
    require(type(record.get("size")) is int and record["size"] > 0, "Manifest file size must be positive")
    digest = record.get("sha256")
    require(isinstance(digest, str) and re.fullmatch(r"[0-9a-fA-F]{64}", digest),
            "Manifest file sha256 must contain 64 hexadecimal characters")


def validate_apk_record(record, plan):
    validate_file_record(record)
    abi = record.get("abi")
    require(abi in ABIS, "Manifest APK has an unsupported ABI")
    require(record.get("name") == apk_name(plan, abi), "Manifest APK filename is not canonical")


def release_assets(release):
    assets = release.get("assets")
    require(isinstance(assets, list) and all(isinstance(asset, dict) for asset in assets),
            "Release assets must be an array of objects")
    require(all(isinstance(asset.get("name"), str) for asset in assets),
            "Release asset names must be strings")
    return assets


def expected_asset_names(plan):
    return {apk_name(plan, abi) for abi in ABIS} | {MANIFEST, CHECKSUMS, MAPPING}


def validate_draft_assets(release, plan):
    names = [asset["name"] for asset in release_assets(release)]
    require(len(names) == len(set(names)) and set(names) <= expected_asset_names(plan),
            "Draft contains duplicate or unexpected assets; refusing to mutate")


def validate_public_assets(manifest, release, plan):
    records = manifest.get("apks")
    require(isinstance(records, list) and len(records) == len(ABIS),
            "Published manifest must contain exactly three ABI APK records")
    for record in records:
        validate_apk_record(record, plan)
    require({record["abi"] for record in records} == set(ABIS), "Manifest contains duplicate or missing ABIs")
    mapping = manifest.get("mapping")
    validate_file_record(mapping)
    require(mapping.get("name") == MAPPING, "Manifest mapping filename must be mapping.txt")
    assets = release_assets(release)
    require(all(asset.get("state") == "uploaded" for asset in assets),
            "Published release assets must all have state uploaded")
    names = [asset["name"] for asset in assets]
    expected = expected_asset_names(plan)
    require(len(names) == len(expected) and set(names) == expected,
            "Published release must contain exactly three APKs, release-manifest.json, SHA256SUMS and mapping.txt")
    sizes = {asset["name"]: asset.get("size") for asset in assets}
    require(all(type(size) is int and size > 0 for size in sizes.values()),
            "Published asset sizes must be positive integers")
    require(all(sizes[record["name"]] == record["size"] for record in [*records, mapping]),
            "Published file asset size does not match its manifest")


def metadata_matches(manifest, plan):
    """True when every plan metadata key equals the rolling manifest exactly."""
    return isinstance(manifest, dict) and type(manifest.get("version_code")) is int \
        and all(manifest.get(key) == plan.get(key) for key in METADATA)


def verify_release(plan, release, git, gh):
    resolved = git.tag_sha(plan["tag"])
    if plan["channel"] == "foxfire":
        return verify_rolling_release(plan, release, resolved, gh)
    if resolved is not None:
        require(resolved == plan["sha"], f"Tag SHA conflict for {plan['tag']}")
    if release is None:
        return False
    if release.get("draft"):
        require(resolved == plan["sha"] or release.get("target_commitish") == plan["sha"],
                "Draft without matching tag must target the exact source SHA")
        validate_draft_assets(release, plan)
        manifest = gh.manifest(release)
        if manifest is not None:
            same_metadata(manifest, plan)
        debug(f"Matching draft can be retried: {plan['tag']}")
        return False
    require(resolved == plan["sha"], "Published release tag is missing or mismatched")
    require(release.get("prerelease") is (plan["channel"] != "hearth"), "Release prerelease flag conflict")
    manifest = gh.manifest(release)
    require(manifest is not None, "Published release has no manifest; cannot overwrite")
    same_metadata(manifest, plan)
    validate_public_assets(manifest, release, plan)
    debug(f"Published release is immutable and already matches: {plan['tag']}")
    return True


def verify_rolling_release(plan, release, resolved, gh):
    """The rolling release only skips publication when it is fully current."""
    if release is None:
        require(resolved is None or resolved == plan["sha"], f"Tag SHA conflict for {plan['tag']}")
        return False
    if release.get("draft"):
        # A hidden draft keeps stale assets and manifests from an interrupted
        # update; the update flow replaces them and force-moves the tag.
        require(resolved == plan["sha"] or release.get("target_commitish") == plan["sha"],
                "Draft without matching tag must target the exact source SHA")
        debug(f"Matching rolling draft can be retried: {plan['tag']}")
        return False
    manifest = gh.manifest(release)
    require(manifest is not None, "Published rolling release has no manifest")
    if not metadata_matches(manifest, plan):
        debug(f"Rolling release differs from the plan and will be updated: {plan['tag']}")
        return False
    require(release.get("prerelease") is True, "Release prerelease flag conflict")
    require(resolved == plan["sha"], f"Tag SHA conflict for {plan['tag']}")
    try:
        validate_public_assets(manifest, release, plan)
    except ReleaseError as exc:
        debug(f"Rolling release assets are not fully current: {plan['tag']}: {exc}")
        return False
    debug(f"Rolling release is already current: {plan['tag']}")
    return True


def tag_channel(tag):
    if not isinstance(tag, str) or not TAG_RE.fullmatch(tag):
        return None
    if "-" not in tag:
        return FOXFIRE_TAG if tag == FOXFIRE_TAG else "hearth"
    return tag.split("-", 1)[1].split(".", 1)[0]


def published_manifests(releases, gh, channel):
    for release in releases:
        if release.get("draft") or tag_channel(release.get("tag_name")) != channel:
            continue
        manifest = gh.manifest(release)
        require(manifest is not None,
                f"Published {channel} release has no manifest: {release.get('tag_name')}; cannot verify version order")
        yield release, manifest


def semantic_base(manifest):
    channel = manifest.get("channel")
    require(isinstance(channel, str) and channel in CHANNELS, "Invalid manifest channel")
    name = manifest.get("version_name")
    require(isinstance(name, str), "Manifest version_name must be a string")
    day = parse_date(manifest.get("date"))
    suffix = "" if channel == "hearth" else f"-{channel}.{day:%Y%m%d}"
    if channel == "foxfire":
        # A same-day rebuild ordinal (".2", ".3", ...) trails the date suffix.
        head, sep, tail = name.partition(f"{suffix}.")
        if sep and tail.isdigit() and "." not in tail and tail != "0":
            suffix = f"{suffix}.{tail}"
    require(not suffix or name.endswith(suffix), "Manifest version suffix does not match channel/date")
    base = version(name[:-len(suffix)] if suffix else name)
    return tuple(int(part) for part in base.split("."))


def check_first_trail_releases(plan, releases):
    if plan.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
        require(not any(tag_channel(item.get("tag_name")) == "trail" and item["tag_name"] != plan["tag"]
                        for item in releases), "Another Trail release or draft already exists")


def monotonic(plan, releases, gh):
    # Each channel has its own application ID and Android upgrade sequence.
    check_first_trail_releases(plan, releases)
    proposed_base = semantic_base(plan)
    for release, manifest in published_manifests(releases, gh, plan["channel"]):
        require(manifest.get("channel") == plan["channel"], "Published tag and manifest channel conflict")
        code = manifest.get("version_code")
        require(type(code) is int and MIN_CODE <= code <= MAX_CODE,
                f"Invalid published version_code: {release.get('tag_name')}")
        require(plan["version_code"] > code,
                f"Backfill rejected: {plan['version_code']} does not exceed published {code}")
        require(proposed_base >= semantic_base(manifest),
                f"Semantic version rollback rejected: {plan['version_name']} follows {manifest.get('version_name')}")


def published_foxfire(releases):
    """The published rolling Foxfire release; hidden drafts and absent releases yield None."""
    release = exact_release(releases, FOXFIRE_TAG)
    if release is None or release.get("draft") or not release.get("prerelease"):
        return None
    return release


def trail_source_window(day):
    # Friday night's Foxfire carries Friday's own commits under HEAD selection,
    # so the completed week ends on the Friday itself.
    return day - timedelta(days=6), day


def trail_source(day, releases, git, gh, today=None):
    """Select the rolling Foxfire release as the weekly Trail source by manifest date."""
    release = published_foxfire(releases)
    if release is None:
        return None
    manifest = gh.manifest(release)
    require(manifest is not None,
            "Published foxfire release has no manifest; cannot select a weekly source")
    require(manifest.get("channel") == "foxfire", "Foxfire tag has a different manifest channel")
    source_day = parse_date(manifest.get("date"))
    start, end = trail_source_window(day)
    if source_day > end:
        raise ReleaseError(f"Rolling foxfire source {source_day} is newer than the trail source window ending {end}")
    if source_day < start:
        debug(f"Rolling foxfire source {source_day} is older than the trail week {day}")
        return None
    candidate = validate_metadata(manifest, git, today, releases, gh)
    require(verify_release(candidate, release, git, gh), "Rolling foxfire source release is incomplete")
    return candidate


def verify_trail_lineage(plan, releases, git, gh, today=None):
    if plan.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
        return  # validate_metadata already checked the fixed master source.
    release = exact_release(releases, plan["source_tag"])
    require(release is not None and not release.get("draft") and release.get("prerelease"),
            "Trail source must be a published foxfire prerelease")
    manifest = gh.manifest(release)
    require(manifest is not None, "Trail source has no downloadable manifest")
    source = validate_metadata(manifest, git, today, releases, gh)
    require(source["channel"] == "foxfire" and source["sha"] == plan["sha"]
            and source["tag"] == plan["source_tag"], "Trail source lineage mismatch")
    start, end = trail_source_window(parse_date(plan["date"]))
    require(start <= parse_date(source["date"]) <= end,
            "Trail source date is outside the completed week")
    require(verify_release(source, release, git, gh), "Trail source release is incomplete")


def prepare(channel, supplied_date, requested_version, git, gh, today=None, *, first_trail=False):
    if first_trail:
        require(channel == "trail" and supplied_date is None and requested_version is None,
                "--first-trail requires trail with no explicit date or version")
        require(today is not None and today >= FIRST_TRAIL_DATE,
                f"--first-trail requires an original --as-of on or after {FIRST_TRAIL_DATE}")
        day = FIRST_TRAIL_DATE
    elif channel == "foxfire" and supplied_date is None:
        day = None  # HEAD mode: the source commit decides its own release day.
    else:
        day = selected_date(channel, supplied_date, today)
    if requested_version is not None:
        version(requested_version)
    require(channel != "hearth" or requested_version is not None, "Hearth requires --version")
    git.check()
    source_tag = None
    releases = gh.releases()
    if first_trail:
        sha = FIRST_TRAIL_SHA
    elif channel == "trail":
        source = trail_source(day, releases, git, gh, today)
        sha = source["sha"] if source else None
        source_tag = source["tag"] if source else None
    elif channel == "foxfire" and day is None:
        sha = git.head()
        day = git.commit_day(sha)
        require(day <= (today or datetime.now(LOCAL_TZ).date()), "Source commit is dated in the future")
        debug(f"Foxfire HEAD source {sha[:10]} is dated {day.isoformat()}")
    else:
        sha = git.head() if channel == "hearth" else git.daily_source(day)
    if sha is None:
        debug(f"No eligible source for {channel} {day}; skipping")
        return build_plan(channel, day)
    git.ancestor(sha)
    base, floor = git.properties(sha)
    require(requested_version is None or requested_version == base,
            "Requested version must match selected source VERSION_NAME")
    build = next_foxfire_build(day, sha, releases, gh) if channel == "foxfire" else 0
    plan = build_plan(channel, day, sha, base, floor, source_tag, first_trail=first_trail, build=build)
    release = exact_release(releases, plan["tag"])
    if verify_release(plan, release, git, gh):
        plan["publish"] = False
    else:
        monotonic(plan, releases, gh)
    debug(f"Prepared {plan['tag']} from {sha}; publish={plan['publish']}")
    return plan


def resume(plan, git, gh, today=None):
    require(isinstance(plan, dict) and type(plan.get("publish")) is bool, "Plan requires boolean publish")
    if plan.get("sha") is None:
        require(not plan["publish"], "A publishable plan must have a source SHA")
        channel = plan.get("channel")
        require(isinstance(channel, str) and channel in CHANNELS, "Unknown saved plan channel")
        day = selected_date(channel, plan.get("date"), today, saved=True)
        expected = build_plan(channel, day)
        same_metadata(plan, expected)
        debug("Saved plan has no source; preserving skip")
        return expected
    git.check()
    releases = gh.releases()
    validated = validate_metadata(plan, git, today, releases, gh)
    existing = verify_release(validated, exact_release(releases, plan["tag"]), git, gh)
    if existing:
        validated["publish"] = False
    else:
        if plan["channel"] == "trail":
            verify_trail_lineage(validated, releases, git, gh, today)
        require(plan["publish"], "Saved immutable skip no longer has its published release")
        monotonic(validated, releases, gh)
    debug(f"Resumed original {validated['tag']} from {validated['sha']}; publish={validated['publish']}")
    return validated


def apk_assets(directory, plan):
    directory = Path(directory)
    require(directory.is_dir(), "APK directory does not exist")
    paths = sorted(directory.rglob("*.apk"))
    require(len(paths) == len(ABIS), "Exactly three ABI APKs are required")
    expected = {apk_name(plan, abi): abi for abi in ABIS}
    records, seen = [], set()
    for path in paths:
        require(path.name in expected, f"APK filename does not match release plan: {path.name}")
        abi = expected[path.name]
        require(abi not in seen, f"Duplicate ABI APK: {abi}")
        records.append(dict(file_record(path), abi=abi))
        seen.add(abi)
    return paths, records


def file_record(path):
    path = Path(path)
    require(not path.is_symlink() and path.is_file(), "Asset must be a regular non-symlink file")
    size = path.stat().st_size
    require(size > 0, f"Empty asset: {path.name}")
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(HASH_CHUNK_BYTES), b""):
            digest.update(chunk)
    return dict(name=path.name, sha256=digest.hexdigest(), size=size)


def release_notes(plan, git):
    source = f"来源版本：{plan['source_tag']}\n" if plan.get("source_tag") else ""
    if plan.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
        source = "首版 Trail 直接选自 master 的指定提交。\n"
    return (f"# Badger {plan['version_name']}\n\n渠道：{plan['channel']}\n"
            f"发布日期（UTC+8）：{plan['date']}\n版本号：{plan['version_code']}\n"
            f"来源提交：{plan['sha']}\n{source}\n## 来源提交的更新日志\n\n"
            + git.show(plan["sha"], "CHANGELOG.md") + "\n")


def verify_uploaded_draft(plan, manifest, paths, git, gh):
    resolved = git.tag_sha(plan["tag"])
    require(resolved is None or resolved == plan["sha"], "Tag changed during draft upload")
    releases = gh.releases()
    check_first_trail_releases(plan, releases)
    current = exact_release(releases, plan["tag"])
    require(current is not None and current.get("draft") is True,
            "Release must still be a draft after upload")
    require(resolved == plan["sha"] or current.get("target_commitish") == plan["sha"],
            "Draft target changed during upload")
    validate_public_assets(manifest, current, plan)
    expected_sizes = {path.name: path.stat().st_size for path in paths}
    require(all(asset["size"] == expected_sizes[asset["name"]] for asset in current["assets"]),
            "Uploaded asset size differs from verified local file")
    debug(f"Verified all six uploaded draft assets for {plan['tag']}")


def release_title(plan):
    return FOXFIRE_TITLE if plan["channel"] == "foxfire" else f"Badger {plan['version_name']}"


def move_rolling_tag(plan, resolved, gh):
    """Force-move the rolling tag ref to the planned SHA; create the ref when missing."""
    if resolved is None:
        gh.call("api", "-X", "POST", f"repos/{gh.repo}/git/refs",
                "-f", f"ref=refs/tags/{plan['tag']}", "-f", f"sha={plan['sha']}")
        return
    gh.call("api", "-X", "PATCH", f"repos/{gh.repo}/git/refs/tags/{plan['tag']}",
            "-f", f"sha={plan['sha']}", "-F", "force=true")


def stage_rolling_update(plan, release, git, gh, common):
    """Hide the rolling release, move its tag, retitle it and drop superseded assets."""
    gh.release_call("edit", plan["tag"], "--draft=true")
    move_rolling_tag(plan, git.tag_sha(plan["tag"]), gh)
    gh.release_call("edit", plan["tag"], *common)
    expected = expected_asset_names(plan)
    for asset in release_assets(release):
        if asset["name"] not in expected:
            gh.release_call("delete-asset", plan["tag"], asset["name"])


def upload_draft(plan, paths, records, mapping, notes, release, git, gh, schema):
    with tempfile.TemporaryDirectory(prefix="badger-publish-") as directory:
        root = Path(directory)
        mapping_record = file_record(mapping)
        manifest = dict(plan, apks=records, mapping=mapping_record, room_schema=schema)
        write_json(root / MANIFEST, manifest)
        sums = "".join(f"{item['sha256']}  {item['name']}\n" for item in [*records, mapping_record])
        (root / CHECKSUMS).write_text(sums, encoding="utf-8")
        notes_path = root / "notes.md"
        notes_path.write_text(notes, encoding="utf-8")
        uploads = [*paths, mapping, root / MANIFEST, root / CHECKSUMS]
        common = ["--title", release_title(plan), "--notes-file", str(notes_path)]
        if release is None:
            gh.release_call("create", plan["tag"], "--draft", "--target", plan["sha"], *common)
        elif plan["channel"] == "foxfire":
            stage_rolling_update(plan, release, git, gh, common)
        else:
            gh.release_call("edit", plan["tag"], *common)
        gh.release_call("upload", plan["tag"], *[str(path.resolve()) for path in uploads], "--clobber")
        verify_uploaded_draft(plan, manifest, uploads, git, gh)
        gh.release_call("edit", plan["tag"], "--draft=false",
                        f"--prerelease={'false' if plan['channel'] == 'hearth' else 'true'}",
                        f"--latest={'true' if plan['channel'] == 'hearth' else 'false'}")


def record_published_room_schema(schema, git, gh):
    if room_schema.match_schema(schema, room_schema.published_schemas(git)):
        return
    ref = f"refs/tags/{room_schema.TAG_PREFIX}{schema['version']}"
    try:
        gh.call("api", "-X", "POST", f"repos/{gh.repo}/git/refs",
                "-f", f"ref={ref}", "-f", f"sha={schema['sha']}")
    except (ReleaseError, subprocess.TimeoutExpired):
        # A retry can observe a ref created before the previous request timed out.
        if not room_schema.match_schema(schema, room_schema.published_schemas(git)):
            raise
    debug(f"Registered {ref} from published source {schema['sha']}")


def visible_room_schemas(git, gh, releases):
    published = room_schema.published_schemas(git)
    for release in sorted(releases, key=lambda item: item.get("published_at") or ""):
        tag = release.get("tag_name")
        if release.get("draft") is not False or tag_channel(tag) is None:
            continue
        sha = git.tag_sha(tag)
        require(sha is not None, f"Public release {tag} has no source tag")
        schema = room_schema.source_schema(git, sha)
        if room_schema.match_schema(schema, published):
            continue
        manifest = gh.manifest(release)
        require(isinstance(manifest, dict) and manifest.get("tag") == tag and manifest.get("sha") == sha,
                f"Cannot identify the Room schema of the public release {tag}")
        declared = manifest.get("room_schema")
        require(declared is None or declared == schema, f"Public release {tag} has mismatched Room metadata")
        published[schema["version"]] = schema
    return published


def protect_rolling_room_schema(release, git, gh, published):
    if release is not None and release.get("draft") is False:
        previous = room_schema.source_schema(git, git.tag_sha(release["tag_name"]))
        record_published_room_schema(published[previous["version"]], git, gh)


def publish(plan, directory, git, gh, today=None, *, mapping=None, expected_cert_sha256=None, sdk=None):
    require(isinstance(plan, dict) and type(plan.get("publish")) is bool, "Plan requires boolean publish")
    if not plan["publish"] and plan.get("sha") is None:
        if plan.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
            resume(plan, git, gh, today)
        debug("Plan has no release source; skipping")
        return
    git.check()
    releases = gh.releases()
    validated = validate_metadata(plan, git, today, releases, gh)
    release = exact_release(releases, plan["tag"])
    schema = room_schema.source_schema(git, validated["sha"])
    if verify_release(validated, release, git, gh):
        published = visible_room_schemas(git, gh, releases)
        record_published_room_schema(published[schema["version"]], git, gh)
        return
    require(plan["publish"], "Saved skip no longer has a verified public release")
    if plan["channel"] == "trail":
        verify_trail_lineage(plan, releases, git, gh, today)
    monotonic(plan, releases, gh)
    published = visible_room_schemas(git, gh, releases)
    if room_schema.match_schema(schema, published):
        record_published_room_schema(published[schema["version"]], git, gh)
    if plan["channel"] == "foxfire":
        protect_rolling_room_schema(release, git, gh, published)
    paths, records = apk_assets(directory, plan)
    require(mapping is not None and Path(mapping).name == MAPPING, "--mapping must reference mapping.txt")
    mapping = Path(mapping)
    verify_apks(validated, Path(directory), resolve_sdk(sdk), expected_cert_sha256)
    debug(f"Verified APK signer, identity and ABI before publishing {plan['tag']}")
    notes = release_notes(plan, git)
    upload_draft(validated, paths, records, mapping, notes, release, git, gh, schema)
    require(git.tag_sha(plan["tag"]) == plan["sha"], "Published tag does not resolve to source SHA")
    record_published_room_schema(schema, git, gh)
    debug(f"Published {plan['tag']} with three ABI APKs")


def require_first_trail_dispatch():
    require(os.environ.get("GITHUB_EVENT_NAME") == "workflow_dispatch",
            "First Trail requires a manual workflow_dispatch")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    prepare_parser = commands.add_parser("prepare")
    prepare_parser.add_argument("--channel", choices=CHANNELS, required=True)
    prepare_parser.add_argument("--date")
    prepare_parser.add_argument("--version")
    prepare_parser.add_argument("--first-trail", action="store_true", help="Use the approved first Trail master commit")
    prepare_parser.add_argument("--as-of", help="Original workflow local date (YYYY-MM-DD), never future")
    prepare_parser.add_argument("--output", type=Path, required=True)
    resume_parser = commands.add_parser("resume")
    resume_parser.add_argument("--plan", type=Path, required=True)
    resume_parser.add_argument("--output", type=Path, required=True)
    publish_parser = commands.add_parser("publish")
    publish_parser.add_argument("--plan", type=Path, required=True)
    publish_parser.add_argument("--apk-dir", type=Path, required=True)
    publish_parser.add_argument("--mapping", type=Path, required=True)
    publish_parser.add_argument("--expected-cert-sha256", required=True)
    publish_parser.add_argument("--sdk", type=Path, help="Android SDK root; defaults to ANDROID_HOME")
    check_room_parser = commands.add_parser("check-room")
    check_room_parser.add_argument("--output", type=Path, required=True)
    check_room_parser.add_argument("--include-public-releases", action="store_true")
    exports_parser = commands.add_parser("verify-room-exports")
    exports_parser.add_argument("--source", type=Path, default=Path("."))
    args = parser.parse_args(argv)
    try:
        git = Git()
        if args.command == "check-room":
            published = None
            if args.include_public_releases:
                gh = GitHub()
                published = visible_room_schemas(git, gh, gh.releases())
            write_json(args.output, room_schema.check_worktree(git, published=published))
            return 0
        if args.command == "verify-room-exports":
            room_schema.verify_built_exports(git, args.source)
            return 0
        gh = GitHub()
        if args.command == "prepare":
            if args.first_trail:
                require_first_trail_dispatch()
            as_of = selected_date("hearth", args.as_of) if args.as_of else None
            plan = prepare(args.channel, args.date or None, args.version or None, git, gh,
                           today=as_of, first_trail=args.first_trail)
            write_json(args.output, plan)
        else:
            plan = load_json(args.plan.read_text(encoding="utf-8"), str(args.plan))
            if isinstance(plan, dict) and plan.get("source_kind") == FIRST_TRAIL_SOURCE_KIND:
                require_first_trail_dispatch()
            if args.command == "resume":
                write_json(args.output, resume(plan, git, gh))
            else:
                publish(plan, args.apk_dir, git, gh, mapping=args.mapping,
                        expected_cert_sha256=args.expected_cert_sha256, sdk=args.sdk)
        return 0
    except (ReleaseError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        debug(f"ERROR: {exc}")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())

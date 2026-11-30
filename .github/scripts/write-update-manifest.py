#!/usr/bin/env python3
"""Generate update-manifest.json for Knotwork CI release and nightly builds."""

from __future__ import annotations

import argparse
import hashlib
import json
import re
from datetime import datetime, timezone
from pathlib import Path

DEFAULT_NOTES_LIMIT = 4000


def parse_gradle_version(gradle_file: Path) -> tuple[str, int]:
    """Read versionName and versionCode literals from app/build.gradle.kts."""
    content = gradle_file.read_text(encoding="utf-8")
    code_match = re.search(r"(?m)^\s*versionCode\s*=\s*(\d+)\b", content)
    name_match = re.search(r'(?m)^\s*versionName\s*=\s*"([^"]+)"', content)
    if not code_match or not name_match:
        raise ValueError(f"Could not extract versionCode and versionName from {gradle_file}")
    return name_match.group(1), int(code_match.group(1))


def extract_changelog_section(changelog_file: Path, version_name: str, limit: int = DEFAULT_NOTES_LIMIT) -> str:
    """Extract release notes for a specific version heading from CHANGELOG.md."""
    if not changelog_file.is_file():
        return ""
    lines = changelog_file.read_text(encoding="utf-8").splitlines()
    heading_pattern = re.compile(rf"^##\s+\[{re.escape(version_name)}](?:\([^)]*\))?(?:\s+-\s+.*)?$")
    collecting = False
    collected: list[str] = []
    for line in lines:
        if heading_pattern.match(line.strip()):
            collecting = True
            continue
        if collecting and line.startswith("## "):
            break
        if collecting:
            collected.append(line)
    text = "\n".join(collected).strip()
    if len(text) > limit:
        text = text[: limit - 3].rstrip() + "..."
    return text


def compute_sha256(path: Path) -> str:
    """Compute lowercase hexadecimal SHA-256 digest of a file."""
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def build_manifest(
    *,
    channel: str,
    tag: str,
    version_name: str,
    version_code: int,
    git_sha: str,
    short_sha: str,
    package_id: str,
    signing: str,
    apk_path: Path,
    asset_url: str,
    release_notes: str = "",
    built_at: str | None = None,
) -> dict[str, object]:
    """Construct an immutable update-manifest v1 payload for the given APK."""
    if channel not in {"stable", "nightly"}:
        raise ValueError(f"Unsupported update channel: {channel!r}")
    if signing not in {"release", "debug"}:
        raise ValueError(f"Unsupported signing identity: {signing!r}")
    if not apk_path.is_file():
        raise FileNotFoundError(f"APK file does not exist: {apk_path}")

    timestamp = built_at or datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    sha256_hex = compute_sha256(apk_path)
    size_bytes = apk_path.stat().st_size

    return {
        "schemaVersion": 1,
        "channel": channel,
        "tag": tag,
        "versionName": version_name,
        "versionCode": version_code,
        "gitSha": git_sha,
        "shortSha": short_sha,
        "builtAt": timestamp,
        "packageId": package_id,
        "signing": signing,
        "assetName": apk_path.name,
        "assetUrl": asset_url,
        "assetSha256": sha256_hex,
        "assetSizeBytes": size_bytes,
        "releaseNotes": release_notes.strip(),
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Write Knotwork update-manifest.json.")
    parser.add_argument("--channel", required=True, choices=("stable", "nightly"))
    parser.add_argument("--tag", required=True)
    parser.add_argument("--gradle-file", type=Path, help="Path to app/build.gradle.kts")
    parser.add_argument("--version-name", help="Override versionName")
    parser.add_argument("--version-code", type=int, help="Override versionCode")
    parser.add_argument("--git-sha", required=True)
    parser.add_argument("--short-sha", help="Short SHA (defaults to first 7 chars of --git-sha)")
    parser.add_argument("--package-id", required=True)
    parser.add_argument("--signing", required=True, choices=("release", "debug"))
    parser.add_argument("--apk-path", required=True, type=Path)
    parser.add_argument("--asset-url", required=True)
    parser.add_argument("--changelog-file", type=Path, help="Optional CHANGELOG.md to extract notes from")
    parser.add_argument("--notes-file", type=Path, help="Optional UTF-8 file containing release notes")
    parser.add_argument("--release-notes", default="", help="Inline release notes string")
    parser.add_argument("--built-at", help="Optional RFC3339 UTC timestamp override")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()

    version_name = args.version_name
    version_code = args.version_code
    if args.gradle_file is not None:
        parsed_name, parsed_code = parse_gradle_version(args.gradle_file)
        if version_name is None:
            version_name = parsed_name
        if version_code is None:
            version_code = parsed_code

    if not version_name or version_code is None:
        parser.error("Provide both --version-name and --version-code, or supply --gradle-file.")

    short_sha = args.short_sha or args.git_sha[:7]
    notes = args.release_notes
    if not notes and args.notes_file is not None and args.notes_file.is_file():
        notes = args.notes_file.read_text(encoding="utf-8")
    if not notes and args.changelog_file is not None:
        notes = extract_changelog_section(args.changelog_file, version_name)
    if len(notes) > DEFAULT_NOTES_LIMIT:
        notes = notes[: DEFAULT_NOTES_LIMIT - 3].rstrip() + "..."

    manifest = build_manifest(
        channel=args.channel,
        tag=args.tag,
        version_name=version_name,
        version_code=version_code,
        git_sha=args.git_sha,
        short_sha=short_sha,
        package_id=args.package_id,
        signing=args.signing,
        apk_path=args.apk_path,
        asset_url=args.asset_url,
        release_notes=notes,
        built_at=args.built_at,
    )

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

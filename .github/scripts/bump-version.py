#!/usr/bin/env python3
"""Atomically bump the Zhiwen app version across Gradle, docs, and store metadata.

Usage:
    python3 .github/scripts/bump-version.py --bump patch
    python3 .github/scripts/bump-version.py --bump minor
    python3 .github/scripts/bump-version.py --bump major
    python3 .github/scripts/bump-version.py --version 1.2.0 --date 2026-12-01
"""

from __future__ import annotations

import argparse
import datetime as dt
import re
import sys
from pathlib import Path

LOCALES = ("en-US", "zh-CN", "es-ES", "ru-RU")
MAX_CHANGELOG_CHARS = 500

VERSION_CODE_RE = re.compile(r"(^\s*versionCode\s*=\s*)(\d+)(\s*$)", re.MULTILINE)
VERSION_NAME_RE = re.compile(r'(^\s*versionName\s*=\s*")(\d+\.\d+\.\d+)("\s*$)', re.MULTILINE)
UNRELEASED_COMPARE_RE = re.compile(
    r"^(\[Unreleased\]:\s*(\S+)/compare/v)(\S+?)(\.\.\.HEAD\s*)$",
    re.MULTILINE,
)
ROADMAP_LINE_RE = re.compile(r"(current (?:pre-release|stable) line \(`)(\d+\.\d+\.x)(`\))")


def parse_semver(version: str) -> tuple[int, int, int]:
    match = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", version.strip())
    if not match:
        raise ValueError(f"Invalid semantic version: {version!r}")
    return int(match.group(1)), int(match.group(2)), int(match.group(3))


def compute_next_version(current: str, bump: str) -> str:
    major, minor, patch = parse_semver(current)
    if bump == "patch":
        return f"{major}.{minor}.{patch + 1}"
    if bump == "minor":
        return f"{major}.{minor + 1}.0"
    if bump == "major":
        return f"{major + 1}.0.0"
    raise ValueError(f"Unsupported bump kind: {bump!r}")


def minor_line(version: str) -> str:
    major, minor, _ = parse_semver(version)
    return f"{major}.{minor}.x"


def read_gradle_version(gradle_file: Path) -> tuple[str, int]:
    text = gradle_file.read_text(encoding="utf-8")
    code_match = VERSION_CODE_RE.search(text)
    name_match = VERSION_NAME_RE.search(text)
    if not code_match or not name_match:
        raise ValueError(f"Could not locate versionCode/versionName in {gradle_file}")
    return name_match.group(2), int(code_match.group(2))


def update_gradle(gradle_file: Path, new_version: str, new_code: int, dry_run: bool) -> None:
    text = gradle_file.read_text(encoding="utf-8")
    updated, code_count = VERSION_CODE_RE.subn(rf"\g<1>{new_code}\g<3>", text, count=1)
    updated, name_count = VERSION_NAME_RE.subn(rf"\g<1>{new_version}\g<3>", updated, count=1)
    if code_count != 1 or name_count != 1:
        raise ValueError(f"Failed to update versionCode/versionName in {gradle_file}")
    if not dry_run:
        gradle_file.write_text(updated, encoding="utf-8")


def update_changelog(
    changelog_file: Path,
    new_version: str,
    release_date: str,
    summary: str | None,
    dry_run: bool,
) -> None:
    text = changelog_file.read_text(encoding="utf-8")
    if re.search(rf"^##\s+\[{re.escape(new_version)}\]", text, re.MULTILINE):
        raise ValueError(f"CHANGELOG.md already contains a section for [{new_version}]")

    unreleased_header = "## [Unreleased]"
    if unreleased_header not in text:
        raise ValueError("CHANGELOG.md is missing '## [Unreleased]'")

    entry_lines = (
        f"## [Unreleased]\n\n"
        f"## [{new_version}] - {release_date}\n\n"
        f"### Fixed\n\n"
        f"- {summary or f'Maintenance updates for {new_version}.'}"
    )
    updated = text.replace(unreleased_header, entry_lines, 1)

    compare_match = UNRELEASED_COMPARE_RE.search(updated)
    if not compare_match:
        raise ValueError("CHANGELOG.md is missing '[Unreleased]: .../compare/v<ver>...HEAD' link")
    repo_base = compare_match.group(2)
    replacement_links = (
        f"[Unreleased]: {repo_base}/compare/v{new_version}...HEAD\n"
        f"[{new_version}]: {repo_base}/releases/tag/v{new_version}"
    )
    updated = UNRELEASED_COMPARE_RE.sub(replacement_links, updated, count=1)

    if not dry_run:
        changelog_file.write_text(updated, encoding="utf-8")


def update_readme_en(readme_file: Path, old_version: str, new_version: str, dry_run: bool) -> None:
    text = readme_file.read_text(encoding="utf-8")
    badge_re = re.compile(rf"(img\.shields\.io/badge/version-){re.escape(old_version)}(-)")
    alt_re = re.compile(rf'(alt="Source version ){re.escape(old_version)}(")')
    prose_re = re.compile(rf"(currently at \*\*version ){re.escape(old_version)}(\*\*)")

    updated, n1 = badge_re.subn(rf"\g<1>{new_version}\g<2>", text, count=1)
    updated, n2 = alt_re.subn(rf"\g<1>{new_version}\g<2>", updated, count=1)
    updated, n3 = prose_re.subn(rf"\g<1>{new_version}\g<2>", updated, count=1)
    if n1 != 1 or n2 != 1 or n3 != 1:
        raise ValueError(f"Failed to update all version references in {readme_file}")
    if not dry_run:
        readme_file.write_text(updated, encoding="utf-8")


def update_readme_zh(readme_file: Path, old_version: str, new_version: str, dry_run: bool) -> None:
    if not readme_file.is_file():
        return
    text = readme_file.read_text(encoding="utf-8")
    badge_re = re.compile(rf"(img\.shields\.io/badge/version-){re.escape(old_version)}(-)")
    alt_re = re.compile(rf'(alt="源码版本 ){re.escape(old_version)}(")')
    prose_re = re.compile(rf"(`main` 分支的源码版本为 \*\*){re.escape(old_version)}(\*\*)")

    updated, n1 = badge_re.subn(rf"\g<1>{new_version}\g<2>", text, count=1)
    updated, n2 = alt_re.subn(rf"\g<1>{new_version}\g<2>", updated, count=1)
    updated, n3 = prose_re.subn(rf"\g<1>{new_version}\g<2>", updated, count=1)
    if n1 != 1 or n2 != 1 or n3 != 1:
        raise ValueError(f"Failed to update all version references in {readme_file}")
    if not dry_run:
        readme_file.write_text(updated, encoding="utf-8")


def update_security(security_file: Path, old_version: str, new_version: str, dry_run: bool) -> None:
    text = security_file.read_text(encoding="utf-8")
    old_line = minor_line(old_version)
    new_line = minor_line(new_version)

    updated = re.sub(rf"\b{re.escape(old_version)}\b", new_version, text)
    if old_line != new_line:
        updated = re.sub(rf"\b{re.escape(old_line)}\b", new_line, updated)

    if updated == text:
        raise ValueError(f"No version references updated in {security_file}")
    if not dry_run:
        security_file.write_text(updated, encoding="utf-8")


def update_roadmap(roadmap_file: Path, old_version: str, new_version: str, dry_run: bool) -> None:
    old_line = minor_line(old_version)
    new_line = minor_line(new_version)
    if old_line == new_line or not roadmap_file.is_file():
        return
    text = roadmap_file.read_text(encoding="utf-8")
    updated, count = ROADMAP_LINE_RE.subn(rf"\g<1>{new_line}\g<3>", text, count=1)
    if count != 1:
        raise ValueError(f"Failed to update release line in {roadmap_file}")
    if not dry_run:
        roadmap_file.write_text(updated, encoding="utf-8")


def default_store_notes(new_version: str, summary: str | None) -> dict[str, str]:
    en_note = summary or f"Bug fixes and performance improvements in Zhiwen {new_version}."
    return {
        "en-US": en_note,
        "zh-CN": f"织问 {new_version} 问题修复与性能优化。",
        "es-ES": f"Correcciones de errores y mejoras de rendimiento en Zhiwen {new_version}.",
        "ru-RU": f"Исправления ошибок и улучшения производительности в Zhiwen {new_version}.",
    }


def write_store_changelogs(
    root: Path,
    new_version: str,
    new_code: int,
    summary: str | None,
    dry_run: bool,
) -> list[Path]:
    notes = default_store_notes(new_version, summary)
    created: list[Path] = []
    for locale in LOCALES:
        note = notes[locale].strip()
        if not note or len(note) > MAX_CHANGELOG_CHARS:
            raise ValueError(f"Store changelog for {locale} must be 1..{MAX_CHANGELOG_CHARS} chars")
        if locale == "en-US" and any(ord(ch) > 127 for ch in note):
            raise ValueError("en-US store changelog must contain plain ASCII characters only")
        target = root / "fastlane" / "metadata" / "android" / locale / "changelogs" / f"{new_code}.txt"
        created.append(target)
        if not dry_run:
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(note + "\n", encoding="utf-8")
    return created


def bump_repo(
    root: Path,
    *,
    bump: str | None = None,
    version: str | None = None,
    release_date: str | None = None,
    summary: str | None = None,
    dry_run: bool = False,
) -> tuple[str, str, int, int]:
    gradle_file = root / "app" / "build.gradle.kts"
    old_version, old_code = read_gradle_version(gradle_file)
    if version:
        parse_semver(version)
        new_version = version.strip()
    elif bump:
        new_version = compute_next_version(old_version, bump)
    else:
        raise ValueError("Provide either --bump or --version")

    if new_version == old_version:
        raise ValueError(f"Target version {new_version} matches current version")

    new_code = old_code + 1
    date_str = release_date or dt.date.today().isoformat()

    update_gradle(gradle_file, new_version, new_code, dry_run=dry_run)
    update_changelog(root / "CHANGELOG.md", new_version, date_str, summary, dry_run=dry_run)
    update_readme_en(root / "README.md", old_version, new_version, dry_run=dry_run)
    update_readme_zh(root / "README.zh-CN.md", old_version, new_version, dry_run=dry_run)
    update_security(root / "SECURITY.md", old_version, new_version, dry_run=dry_run)
    update_roadmap(root / "docs" / "roadmap.md", old_version, new_version, dry_run=dry_run)
    write_store_changelogs(root, new_version, new_code, summary, dry_run=dry_run)

    return old_version, new_version, old_code, new_code


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Bump Zhiwen version across build, docs, and store metadata.")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--bump", choices=("patch", "minor", "major"), help="Semver component to increment")
    group.add_argument("--version", help="Explicit target semver (e.g. 1.2.0)")
    parser.add_argument("--date", help="Release date in YYYY-MM-DD format (default: today)")
    parser.add_argument("--summary", help="Optional one-line ASCII release summary for CHANGELOG and en-US store note")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2], help="Repository root")
    parser.add_argument("--dry-run", action="store_true", help="Validate and print plan without writing files")
    args = parser.parse_args(argv)

    old_version, new_version, old_code, new_code = bump_repo(
        args.root,
        bump=args.bump,
        version=args.version,
        release_date=args.date,
        summary=args.summary,
        dry_run=args.dry_run,
    )
    prefix = "[dry-run] " if args.dry_run else ""
    print(f"{prefix}Bumped version {old_version} ({old_code}) -> {new_version} ({new_code})")
    return 0


if __name__ == "__main__":
    sys.exit(main())

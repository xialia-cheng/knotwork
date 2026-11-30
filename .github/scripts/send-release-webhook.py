#!/usr/bin/env python3
"""Send release or nightly build notifications to an optional webhook endpoint."""

from __future__ import annotations

import argparse
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


def validate_webhook_url(url: str) -> str:
    """Validate that the configured webhook uses HTTPS (or localhost in tests)."""
    parsed = urllib.parse.urlsplit(url.strip())
    if parsed.scheme == "https" and parsed.netloc:
        return url.strip()
    if parsed.scheme == "http" and parsed.hostname in {"127.0.0.1", "localhost"}:
        return url.strip()
    raise ValueError("RELEASE_WEBHOOK_URL must use https:// (except localhost/127.0.0.1 in tests).")


def build_webhook_payload(
    *,
    webhook_url: str,
    manifest: dict[str, object],
    release_url: str,
    repository: str,
    draft: bool,
) -> dict[str, object]:
    """Create a structured notification payload compatible with generic/chat webhooks."""
    channel = str(manifest.get("channel", "stable"))
    tag = str(manifest.get("tag", ""))
    version_name = str(manifest.get("versionName", ""))
    version_code = manifest.get("versionCode", "")
    short_sha = str(manifest.get("shortSha", ""))
    signing = str(manifest.get("signing", "release"))
    asset_name = str(manifest.get("assetName", ""))
    asset_url = str(manifest.get("assetUrl", ""))
    asset_sha256 = str(manifest.get("assetSha256", ""))
    size_mb = float(manifest.get("assetSizeBytes", 0)) / (1024 * 1024)

    status_label = "Draft" if draft else "Published"
    summary_lines = [
        f"[{repository}] {status_label} {channel} build: {tag} (v{version_name} / {version_code} · {short_sha})",
        f"Signing: {signing} | Asset: {asset_name} ({size_mb:.1f} MB)",
        f"SHA-256: {asset_sha256}",
    ]
    if release_url:
        summary_lines.append(f"Release: {release_url}")
    elif asset_url:
        summary_lines.append(f"APK: {asset_url}")
    summary = "\n".join(summary_lines)

    host = (urllib.parse.urlsplit(webhook_url).hostname or "").lower()
    if host.endswith("discord.com") or host.endswith("discordapp.com"):
        return {"content": summary}
    if host.endswith("open.feishu.cn") or host.endswith("open.larksuite.com"):
        return {"msg_type": "text", "content": {"text": summary}}
    if host.endswith("oapi.dingtalk.com"):
        return {"msgtype": "text", "text": {"content": summary}}

    return {
        "event": "release_published",
        "repository": repository,
        "draft": draft,
        "releaseUrl": release_url,
        "text": summary,
        "manifest": manifest,
    }


def post_json(url: str, payload: dict[str, object], timeout_sec: float = 15.0, max_attempts: int = 3) -> int:
    """POST JSON payload with retries and return the HTTP response code."""
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    last_error: Exception | None = None
    for attempt in range(1, max_attempts + 1):
        request = urllib.request.Request(
            url,
            data=body,
            headers={
                "Content-Type": "application/json; charset=utf-8",
                "User-Agent": "Knotwork-Release-Bot/1.0",
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=timeout_sec) as response:
                return int(response.getcode())
        except urllib.error.HTTPError as err:
            last_error = err
            # Do not retry permanent 4xx errors other than 429 rate-limit
            if 400 <= err.code < 500 and err.code != 429:
                raise
        except (urllib.error.URLError, TimeoutError) as err:
            last_error = err

        if attempt < max_attempts:
            time.sleep(float(attempt * 2 - 1))

    assert last_error is not None
    raise last_error


def main() -> int:
    parser = argparse.ArgumentParser(description="Send optional release webhook notification.")
    parser.add_argument("--manifest", required=True, type=Path, help="Path to update-manifest.json")
    parser.add_argument("--repository", required=True, help="owner/repo slug")
    parser.add_argument("--release-url", default="", help="GitHub release HTML URL")
    parser.add_argument("--draft", default="false", choices=("true", "false"))
    parser.add_argument("--strict", action="store_true", help="Exit non-zero if webhook fails")
    args = parser.parse_args()

    raw_url = os.environ.get("RELEASE_WEBHOOK_URL", "").strip()
    if not raw_url:
        print("RELEASE_WEBHOOK_URL secret is not set; skipping webhook notification.")
        return 0

    try:
        webhook_url = validate_webhook_url(raw_url)
        manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
        payload = build_webhook_payload(
            webhook_url=webhook_url,
            manifest=manifest,
            release_url=args.release_url,
            repository=args.repository,
            draft=(args.draft == "true"),
        )
        status = post_json(webhook_url, payload)
        print(f"Release webhook delivered cleanly (HTTP {status}).")
        return 0
    except Exception as exc:  # noqa: BLE001 - intentional boundary for optional webhook
        # Avoid echoing raw secret URL in logs.
        print(f"::warning::Release webhook notification failed ({type(exc).__name__}): {exc}")
        return 1 if args.strict else 0


if __name__ == "__main__":
    raise SystemExit(main())

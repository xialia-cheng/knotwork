#!/usr/bin/env python3
"""Unit tests for write-update-manifest.py and send-release-webhook.py."""

from __future__ import annotations

import http.server
import importlib.util
import json
import os
import subprocess
import sys
import tempfile
import threading
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent


def load_module(name: str, filename: str):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS_DIR / filename)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


write_manifest = load_module("write_update_manifest", "write-update-manifest.py")
send_webhook = load_module("send_release_webhook", "send-release-webhook.py")


class WriteManifestTest(unittest.TestCase):
    def test_parses_real_app_build_gradle(self) -> None:
        gradle_file = SCRIPTS_DIR.parent.parent / "app" / "build.gradle.kts"
        version_name, version_code = write_manifest.parse_gradle_version(gradle_file)
        self.assertRegex(version_name, r"^\d+\.\d+\.\d+")
        self.assertGreater(version_code, 0)

    def test_generates_manifest_with_sha256_and_changelog_notes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            apk = tmp_path / "knotwork-0.14.0-foss-release.apk"
            apk.write_bytes(b"fake-apk-payload-for-hash-check")
            changelog = tmp_path / "CHANGELOG.md"
            changelog.write_text(
                "# Changelog\n\n## [0.14.0] - 2026-11-29\n- Auto-update support\n\n## [0.13.0] - 2026-10-01\n- Older\n",
                encoding="utf-8",
            )
            out = tmp_path / "update-manifest.json"
            proc = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPTS_DIR / "write-update-manifest.py"),
                    "--channel",
                    "stable",
                    "--tag",
                    "v0.14.0",
                    "--version-name",
                    "0.14.0",
                    "--version-code",
                    "21",
                    "--git-sha",
                    "0123456789abcdef0123456789abcdef01234567",
                    "--package-id",
                    "me.lcfuns.zhiwen",
                    "--signing",
                    "release",
                    "--apk-path",
                    str(apk),
                    "--asset-url",
                    "https://github.com/xialia-cheng/knotwork/releases/download/v0.14.0/knotwork-0.14.0-foss-release.apk",
                    "--changelog-file",
                    str(changelog),
                    "--output",
                    str(out),
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            self.assertEqual(proc.returncode, 0)
            data = json.loads(out.read_text(encoding="utf-8"))
            self.assertEqual(data["schemaVersion"], 1)
            self.assertEqual(data["channel"], "stable")
            self.assertEqual(data["tag"], "v0.14.0")
            self.assertEqual(data["versionName"], "0.14.0")
            self.assertEqual(data["versionCode"], 21)
            self.assertEqual(data["shortSha"], "0123456")
            self.assertEqual(data["packageId"], "me.lcfuns.zhiwen")
            self.assertEqual(data["signing"], "release")
            self.assertEqual(data["assetName"], "knotwork-0.14.0-foss-release.apk")
            self.assertEqual(data["assetSizeBytes"], len(b"fake-apk-payload-for-hash-check"))
            self.assertEqual(len(data["assetSha256"]), 64)
            self.assertEqual(data["releaseNotes"], "- Auto-update support")


class SendWebhookTest(unittest.TestCase):
    def test_formats_discord_and_feishu_and_generic_payloads(self) -> None:
        manifest = {
            "channel": "nightly",
            "tag": "nightly",
            "versionName": "0.14.0",
            "versionCode": 21,
            "shortSha": "abc1234",
            "signing": "debug",
            "assetName": "knotwork-0.14.0-nightly-abc1234-foss-debug.apk",
            "assetUrl": "https://github.com/xialia-cheng/knotwork/releases/download/nightly/a.apk",
            "assetSha256": "deadbeef" * 8,
            "assetSizeBytes": 10 * 1024 * 1024,
        }
        discord = send_webhook.build_webhook_payload(
            webhook_url="https://discord.com/api/webhooks/1/tok",
            manifest=manifest,
            release_url="https://github.com/xialia-cheng/knotwork/releases/tag/nightly",
            repository="xialia-cheng/knotwork",
            draft=False,
        )
        self.assertIn("content", discord)
        feishu = send_webhook.build_webhook_payload(
            webhook_url="https://open.feishu.cn/open-apis/bot/v2/hook/abc",
            manifest=manifest,
            release_url="",
            repository="xialia-cheng/knotwork",
            draft=False,
        )
        self.assertEqual(feishu["msg_type"], "text")
        generic = send_webhook.build_webhook_payload(
            webhook_url="https://example.com/hook",
            manifest=manifest,
            release_url="https://github.com/xialia-cheng/knotwork/releases/tag/nightly",
            repository="xialia-cheng/knotwork",
            draft=False,
        )
        self.assertEqual(generic["event"], "release_published")
        self.assertEqual(generic["manifest"]["tag"], "nightly")

    def test_posts_to_local_webhook_server_and_skips_when_unset(self) -> None:
        received: list[dict[str, object]] = []

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_POST(self):
                length = int(self.headers.get("Content-Length", "0"))
                received.append(json.loads(self.rfile.read(length).decode("utf-8")))
                self.send_response(204)
                self.end_headers()

            def log_message(self, format, *args):  # noqa: A002
                return

        with tempfile.TemporaryDirectory() as tmp:
            manifest_path = Path(tmp) / "update-manifest.json"
            manifest_path.write_text(
                json.dumps(
                    {
                        "channel": "nightly",
                        "tag": "nightly",
                        "versionName": "0.14.0",
                        "versionCode": 21,
                        "shortSha": "abc1234",
                        "signing": "release",
                        "assetName": "knotwork.apk",
                        "assetUrl": "https://example.com/knotwork.apk",
                        "assetSha256": "0" * 64,
                        "assetSizeBytes": 2048,
                    },
                ),
                encoding="utf-8",
            )

            env_without = dict(os.environ)
            env_without.pop("RELEASE_WEBHOOK_URL", None)
            skipped = subprocess.run(
                [
                    sys.executable,
                    str(SCRIPTS_DIR / "send-release-webhook.py"),
                    "--manifest",
                    str(manifest_path),
                    "--repository",
                    "xialia-cheng/knotwork",
                ],
                env=env_without,
                check=True,
                capture_output=True,
                text=True,
            )
            self.assertIn("skipping", skipped.stdout.lower())

            server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                env_with = dict(os.environ)
                env_with["RELEASE_WEBHOOK_URL"] = f"http://127.0.0.1:{server.server_port}/hook"
                delivered = subprocess.run(
                    [
                        sys.executable,
                        str(SCRIPTS_DIR / "send-release-webhook.py"),
                        "--manifest",
                        str(manifest_path),
                        "--repository",
                        "xialia-cheng/knotwork",
                        "--release-url",
                        "https://github.com/xialia-cheng/knotwork/releases/tag/nightly",
                        "--strict",
                    ],
                    env=env_with,
                    check=True,
                    capture_output=True,
                    text=True,
                )
                self.assertIn("HTTP 204", delivered.stdout)
                self.assertEqual(len(received), 1)
                self.assertEqual(received[0]["event"], "release_published")
            finally:
                server.shutdown()
                server.server_close()


if __name__ == "__main__":
    unittest.main()

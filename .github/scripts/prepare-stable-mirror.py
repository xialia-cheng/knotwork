"""Stage a static update site from verified Zhiwen release assets."""

import argparse
import hashlib
import html
import json
import re
import shutil
import subprocess
import tempfile
from pathlib import Path
from urllib.parse import urlsplit


REPO = "https://github.com/xialia-cheng/knotwork"
PACKAGE = "me.lcfuns.zhiwen"
METADATA = "update-manifest.json"
SUMS = "SHA256SUMS.txt"
LEGAL = ("LICENSE", "NOTICE")
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")
HEX_DIGEST = re.compile(r"[0-9a-f]{64}")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def mirror_base(url):
    parsed = urlsplit(url)
    require(
        parsed.scheme == "https" and parsed.hostname and parsed.username is None
        and parsed.password is None and not parsed.query and not parsed.fragment
        and not any(character.isspace() or character in '<>\\"' for character in url),
        "Supply the public HTTPS URL of the mirror website directory.",
    )
    return url.rstrip("/") + "/"


def verify_apk(apk, manifest, cert_sha256, signer, aapt):
    with apk.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    require(digest == manifest["assetSha256"], "APK SHA-256 differs from the GitHub manifest.")
    require(apk.stat().st_size == manifest["assetSizeBytes"], "APK byte count differs from the GitHub manifest.")
    output = subprocess.check_output(
        [signer, "verify", "--verbose", "--print-certs", "--min-sdk-version", "24", str(apk)],
        text=True,
    )
    signers = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]+)$", output, re.M)
    require([value.lower() for value in signers] == [cert_sha256], "APK release certificate differs.")
    for scheme in ("v2", "v3"):
        require(
            re.search(rf"^Verified using {scheme} scheme .*: true$", output, re.M),
            f"APK signature scheme {scheme} was not verified.",
        )
    badging = subprocess.check_output([aapt, "dump", "badging", str(apk)], text=True)
    package_line = next(line for line in badging.splitlines() if line.startswith("package:"))
    fields = dict(re.findall(r"(\w+)='([^']*)'", package_line))
    require(
        fields.get("name") == PACKAGE
        and fields.get("versionName") == manifest["versionName"]
        and fields.get("versionCode") == str(manifest["versionCode"]),
        "APK package name or version differs from the GitHub manifest.",
    )
    require("sdkVersion:'34'" in badging.splitlines(), "Unexpected minimum Android API level.")
    require("native-code: 'arm64-v8a'" in badging.splitlines(), "Unexpected APK native ABI.")


def read_release(assets, cert_sha256, signer, aapt):
    manifest = json.loads((assets / METADATA).read_text(encoding="utf-8"))
    version = manifest["versionName"]
    require(VERSION.fullmatch(version), "Expected a stable version in X.Y.Z format.")
    tag = "v" + version
    name = f"zhiwen-{version}-foss-release.apk"
    require(
        manifest.get("schemaVersion") == 1 and manifest.get("channel") == "stable"
        and manifest.get("tag") == tag and manifest.get("packageId") == PACKAGE
        and manifest.get("signing") == "release" and manifest.get("assetName") == name
        and manifest.get("assetUrl") == f"{REPO}/releases/download/{tag}/{name}"
        and re.fullmatch(r"[a-f0-9]{40}", manifest.get("gitSha", "")),
        "The manifest must describe the versioned GitHub stable APK.",
    )
    checksum, filename = (assets / SUMS).read_text(encoding="utf-8").split()
    require(
        HEX_DIGEST.fullmatch(checksum) and checksum == manifest["assetSha256"]
        and filename.lstrip("*") == name,
        "GitHub manifest and SHA256SUMS.txt disagree.",
    )
    verify_apk(assets / name, manifest, cert_sha256, signer, aapt)
    return manifest


def render_home(manifest, release_path):
    version = html.escape(manifest["versionName"])
    asset_name = html.escape(manifest["assetName"])
    digest = html.escape(manifest["assetSha256"])
    size_mb = manifest["assetSizeBytes"] / 1_000_000
    tag = html.escape(manifest["tag"])
    base = html.escape(release_path)
    return f"""<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="description" content="下载织问 Android 正式版与校验文件。">
<title>织问 · 正式版下载</title>
<style>
  :root {{ color-scheme: light dark; font-family: system-ui, sans-serif; }}
  body {{ margin: 0; }}
  main {{ max-width: 38rem; margin: 0 auto; padding: 3rem 1.25rem; line-height: 1.6; }}
  .download {{ display: inline-block; padding: .65rem 1.25rem; border-radius: .45rem;
    background: #30489a; color: white; text-decoration: none; font-weight: 600; }}
  code {{ display: block; overflow-wrap: anywhere; padding: .75rem; border: 1px solid #778397;
    border-radius: .45rem; }}
  nav {{ display: flex; flex-wrap: wrap; gap: .5rem 1rem; }}
</style>
</head>
<body><main>
<h1>织问 {version}</h1>
<p>正式版 · Android 14 及以上 · arm64 · {size_mb:.1f} MB</p>
<p><a class="download" href="{base}/{asset_name}" download>下载签名 APK</a></p>
<p>已安装织问正式版时，可下载后直接覆盖安装。建议先为聊天和流程导出加密备份。</p>
<h2>文件校验</h2>
<p>APK SHA-256</p>
<code>{digest}</code>
<p><a href="{base}/{SUMS}">下载 SHA256SUMS.txt</a></p>
<nav aria-label="项目和许可">
  <a href="{REPO}/releases/tag/{tag}">GitHub 发布页</a>
  <a href="{REPO}">织问源码</a>
  <a href="https://github.com/alexeyw/knotwork">上游 Knotwork</a>
  <a href="{base}/LICENSE">Apache 2.0 许可证</a>
  <a href="{base}/NOTICE">版权与致谢</a>
</nav>
</main></body>
</html>
"""


def stage_site(assets, output, base_url, manifest):
    require(not output.exists(), "Output directory already exists.")
    output.parent.mkdir(parents=True, exist_ok=True)
    release_path = f"releases/{manifest['tag']}"
    if base_url is None:
        metadata = (assets / METADATA).read_text(encoding="utf-8")
    else:
        mirror_manifest = {**manifest, "assetUrl": f"{base_url}{release_path}/{manifest['assetName']}"}
        metadata = json.dumps(mirror_manifest, ensure_ascii=False, indent=2) + "\n"
    with tempfile.TemporaryDirectory(prefix=".zhiwen-mirror-", dir=output.parent) as work:
        site = Path(work) / "site"
        versioned = site / release_path
        stable = site / "stable"
        versioned.mkdir(parents=True)
        stable.mkdir()
        for name in (manifest["assetName"], SUMS, *LEGAL):
            shutil.copyfile(assets / name, versioned / name)
        (versioned / METADATA).write_text(metadata, encoding="utf-8")
        (stable / METADATA).write_text(metadata, encoding="utf-8")
        (site / "index.html").write_text(render_home(manifest, release_path), encoding="utf-8")
        site.rename(output)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, required=True, help="Verified GitHub Release assets directory")
    parser.add_argument("--output", type=Path, required=True, help="New staging directory")
    parser.add_argument("--base-url", help="Public HTTPS site directory. Omit for a portable website.")
    parser.add_argument("--cert-sha256", required=True, help="Official release-signing certificate SHA-256")
    parser.add_argument("--apksigner", default="apksigner")
    parser.add_argument("--aapt", default="aapt")
    args = parser.parse_args()
    try:
        cert = args.cert_sha256.replace(":", "").strip().lower()
        require(HEX_DIGEST.fullmatch(cert), "Expected a 64-character certificate SHA-256.")
        base = mirror_base(args.base_url) if args.base_url else None
        manifest = read_release(args.assets, cert, args.apksigner, args.aapt)
        stage_site(args.assets, args.output, base, manifest)
    except (KeyError, OSError, ValueError, StopIteration, subprocess.CalledProcessError) as error:
        parser.exit(1, f"Mirror preparation failed: {error}\n")
    print(f"Verified and staged {manifest['tag']} at {args.output}")


if __name__ == "__main__":
    main()

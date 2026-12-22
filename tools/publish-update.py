#!/usr/bin/env python3
"""Publish an already-signed PI WEB Android APK to the self-hosted HTTPS feed.

This script never signs and never reads signing keys. The APK must already be
signed with the pinned test-channel certificate (the 0.3.4 baseline signer).
Order: verify -> stage manifest -> upload APK -> re-download APK over HTTPS
and check SHA-256 -> upload latest.json (atomic rename on the server) ->
re-download manifest and check it matches.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request

PINNED_CERT_SHA256 = "9a38ebb9b6e78511f901552c615dd5d13ed4781a4399961c1dc9c42965e5fbe6"
HTTPS_BASE = "https://updates.vioson.dpdns.org/pi-web-updates"
PUBLISH_HOST = "ubuntu@100.122.228.12"  # micro-1 on the tailnet
PUBLISH_KEY = Path.home() / ".ssh" / "piweb_publish"
PROJECT = Path(__file__).resolve().parent.parent


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def fetch(url):
    request = urllib.request.Request(url, headers={"Cache-Control": "no-cache"})
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read()


def remote_latest():
    try:
        return json.loads(fetch(HTTPS_BASE + "/latest.json"))
    except urllib.error.HTTPError as error:
        if error.code == 404:
            return None
        raise


def upload(path, name, digest):
    """Send one file through the restricted publish key; server renames atomically."""
    with open(path, "rb") as stream:
        result = subprocess.run(
            ["ssh", "-i", str(PUBLISH_KEY), "-o", "BatchMode=yes",
             "-o", "StrictHostKeyChecking=yes", PUBLISH_HOST,
             "publish", name, digest],
            stdin=stream, capture_output=True, text=True, timeout=300,
        )
    if result.returncode != 0:
        raise SystemExit(f"upload of {name} failed: {result.stderr.strip()}")
    print(result.stdout.strip())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--notes", default="")
    parser.add_argument("--dry-run", action="store_true",
                        help="verify and stage only; upload nothing")
    args = parser.parse_args()

    env = dict(os.environ)
    jdk = Path.home() / "pi-web-android-build" / "jdk"
    sdk = Path.home() / "pi-web-android-build" / "sdk"
    if jdk.is_dir():
        env["JAVA_HOME"] = str(jdk)
        env["PATH"] = str(jdk / "bin") + os.pathsep + env.get("PATH", "")
    if sdk.is_dir():
        env.setdefault("ANDROID_HOME", str(sdk))

    with tempfile.TemporaryDirectory(prefix="piweb-stage-") as tmp:
        stage_root = Path(tmp)
        # Reuse the project's staging tool: it verifies signer, package,
        # version shape and writes pi-web-updates/{apk,latest.json}.
        staged_run = subprocess.run(
            [sys.executable, str(PROJECT / "tools" / "stage-update.py"),
             str(args.apk), str(stage_root),
             "--cert-sha256", PINNED_CERT_SHA256,
             "--notes", args.notes,
             "--https-base", HTTPS_BASE],
            env=env, capture_output=True, text=True,
        )
        if staged_run.returncode != 0:
            raise SystemExit(
                "staging verification failed: "
                + (staged_run.stderr or staged_run.stdout).strip())
        print(staged_run.stdout.strip())
        staged = stage_root / "pi-web-updates"
        manifest = json.loads((staged / "latest.json").read_text(encoding="utf-8"))
        code = int(manifest["tag_name"].rsplit("-", 1)[1])
        asset = manifest["assets"][0]
        apk_name = asset["name"]
        apk_digest = asset["digest"].removeprefix("sha256:")
        assert sha256_file(staged / apk_name) == apk_digest
        print(f"verified {manifest['tag_name']} {apk_name} sha256:{apk_digest}")
        print(f"signer certificate SHA-256 {PINNED_CERT_SHA256}")

        current = remote_latest()
        if current is not None:
            current_code = int(current["tag_name"].rsplit("-", 1)[1])
            if code < current_code:
                raise SystemExit(
                    f"refusing downgrade: remote is {current['tag_name']}, "
                    f"candidate is {manifest['tag_name']}")
            if code == current_code and current["assets"][0]["digest"] != asset["digest"]:
                raise SystemExit("same versionCode as remote but different APK digest")

        if args.dry_run:
            print("dry-run: nothing uploaded")
            print(json.dumps(manifest, ensure_ascii=False, indent=2))
            return

        upload(staged / apk_name, apk_name, apk_digest)
        downloaded = fetch(f"{HTTPS_BASE}/{apk_name}")
        got = hashlib.sha256(downloaded).hexdigest()
        if got != apk_digest:
            raise SystemExit(f"HTTPS re-download digest mismatch: {got}")
        print(f"HTTPS re-download verified {apk_name}")

        manifest_path = staged / "latest.json"
        upload(manifest_path, "latest.json", sha256_file(manifest_path))
        remote = remote_latest()
        if remote != manifest:
            raise SystemExit("remote latest.json does not match staged manifest")
        print(f"published {HTTPS_BASE}/latest.json -> {manifest['tag_name']}")


if __name__ == "__main__":
    main()

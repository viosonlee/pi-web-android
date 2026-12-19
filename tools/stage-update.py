#!/usr/bin/env python3
"""Stage one signed APK in a private pi-web workspace. No upload or signing."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.parse import urlsplit


def sdk_tool(name, *args):
    executable = shutil.which(name)
    if executable is None:
        executable = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "35.0.0" / name
    return subprocess.check_output([executable, *args], text=True)


def stage(args):
    dest = args.workspace / "pi-web-updates"
    dest.mkdir(exist_ok=True)
    if dest.is_symlink():
        raise SystemExit("Refusing to write through a symlink")
    latest = dest / "latest.json"
    if args.https_base:
        url = urlsplit(args.https_base)
        if (url.scheme != "https" or not url.hostname or url.username is not None
                or url.query or url.fragment or any(c.isspace() for c in args.https_base)):
            raise SystemExit("Expected a credential-free HTTPS directory URL")
    with tempfile.TemporaryDirectory(dir=dest) as tmp:
        candidate = Path(tmp) / "candidate.apk"
        shutil.copyfile(args.apk, candidate)
        if candidate.stat().st_size > 256 * 1024 * 1024:
            raise SystemExit("APK exceeds the app's 256 MiB limit")
        certs = sdk_tool("apksigner", "verify", "--print-certs", candidate)
        signers = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})", certs)
        if signers != [args.cert_sha256.replace(":", "").lower()]:
            raise SystemExit("Signer differs from the trusted testing certificate")
        badging = sdk_tool("aapt", "dump", "badging", candidate)
        match = re.search(r"^package: name='org\.viosonlee\.piweb' versionCode='([1-9]\d*)' versionName='(\d+\.\d+\.\d+)'", badging)
        if not match:
            raise SystemExit("Expected org.viosonlee.piweb and a numeric three-part version")
        code, version = match.groups()
        if latest.exists():
            previous = json.loads(latest.read_text(encoding="utf-8"))
            if previous["certificate_sha256"] != signers[0]:
                raise SystemExit("The update channel uses a different certificate")
            if int(previous["tag_name"].rsplit("-", 1)[1]) >= int(code):
                raise SystemExit("Increase versionCode before staging the next build")
        name = f"pi-web-android-{code}.apk"
        digest = hashlib.sha256()
        with candidate.open("rb") as stream:
            for block in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(block)
        asset = {"name": name, "digest": f"sha256:{digest.hexdigest()}"}
        if args.https_base:
            asset["browser_download_url"] = args.https_base.rstrip("/") + "/" + name
        data = {"tag_name": f"v{version}-{code}", "body": args.notes[:500],
                "certificate_sha256": signers[0], "assets": [asset]}
        manifest = Path(tmp) / "latest.json"
        manifest.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        # Make the payload readable before switching the manifest.
        candidate.replace(dest / name)
        manifest.replace(latest)
        print(latest, data["tag_name"], asset["digest"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("workspace", type=Path, help="Existing private workspace root")
    parser.add_argument("--cert-sha256", required=True, help="Pinned test signer certificate fingerprint")
    parser.add_argument("--notes", default="")
    parser.add_argument("--https-base", help="Optional static HTTPS URL for pi-web-updates/")
    stage(parser.parse_args())

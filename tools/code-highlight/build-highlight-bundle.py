#!/usr/bin/env python3
"""Deterministically bundle pinned official Highlight.js lib/common, without npm or JS execution."""
import argparse
import base64
import hashlib
import io
import json
from pathlib import Path
import re
import tarfile

VERSION = "11.12.0"
TARBALL_URL = f"https://registry.npmjs.org/highlight.js/-/highlight.js-{VERSION}.tgz"
# jmfederico/pi-web v1.202612.4 (57a48a4b2373682e8ab6f5a01332abaefe7752fb),
# package-lock.json packages["node_modules/highlight.js"].integrity
INTEGRITY = "sha512-nbfWpyRMcMrPMmDwJB+dhX/eiaPKtc2RB+0QZskqJ3WjRA/FDS0e9hZrx8EC/lbEv8gXy98FcDbNa/dspAaJMg=="
REQUIRE = re.compile(r"""\brequire\(\s*(['"])([^'"]+)\1\s*\)""")
ALLOWED = re.compile(r"\./(?:core|languages/[a-z0-9-]+)\Z")


def verified_package(archive_path):
    archive = archive_path.read_bytes()
    digest = "sha512-" + base64.b64encode(hashlib.sha512(archive).digest()).decode("ascii")
    if digest != INTEGRITY:
        raise SystemExit("Official Highlight.js tarball integrity mismatch")
    return tarfile.open(fileobj=io.BytesIO(archive), mode="r:gz")


def build(archive_path, adapter_path, out_dir):
    with verified_package(archive_path) as npm:
        def member(relative):
            info = npm.getmember(f"package/{relative}")
            if not info.isfile():
                raise SystemExit(f"Expected regular archive entry: {relative}")
            with npm.extractfile(info) as f:
                return f.read()

        package = json.loads(member("package.json"))
        if (package["name"], package["version"], package["license"]) != ("highlight.js", VERSION, "BSD-3-Clause"):
            raise SystemExit("Unexpected Highlight.js package metadata")
        common = member("lib/common.js").decode("utf-8")
        requires = [m.group(2) for m in REQUIRE.finditer(common)]
        if not requires or requires[0] != "./core" or len(requires) != len(set(requires)) or \
                any(not ALLOWED.fullmatch(path) for path in requires):
            raise SystemExit("Unexpected lib/common dependencies")
        # In 11.12.0 all common.js dependencies are standalone sibling imports.
        dependencies = []
        for path in requires:
            js = member(f"lib/{path[2:]}.js").decode("utf-8")
            if REQUIRE.search(js):
                raise SystemExit("Unexpected nested lib/common dependencies")
            dependencies.append((path, js))
        notice = member("LICENSE")

    adapter = adapter_path.read_text(encoding="utf-8")
    entries = [*dependencies, ("./common", common)]
    parts = [
        f"/*! Highlight.js {VERSION}, BSD-3-Clause. See BSD-3-Clause-highlight.js.txt. */",
        "(function () {\n'use strict';",
        "const factories = Object.create(null);\nconst exportsByName = Object.create(null);",
    ]
    for name, js in entries:
        parts.append(f"factories[{json.dumps(name)}] = function (module, require) {{\n{js}\n}};")
    parts.extend([
        "function load(name) {",
        "    if (Object.prototype.hasOwnProperty.call(exportsByName, name)) return exportsByName[name];",
        "    const factory = factories[name];",
        "    if (typeof factory !== 'function') throw new Error('Missing bundled Highlight.js module');",
        "    const module = { exports: {} };",
        "    factory(module, load);",
        "    exportsByName[name] = module.exports;",
        "    return module.exports;",
        "}",
        'const highlight = load("./common");',
        f'if (highlight.versionString !== "{VERSION}") throw new Error("Unexpected Highlight.js version");',
        adapter.rstrip("\n"),
        "})();\n",
    ])
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / f"pi-web-highlight-common-{VERSION}.js").write_bytes("\n".join(parts).encode("utf-8"))
    (out_dir / "BSD-3-Clause-highlight.js.txt").write_bytes(notice)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tarball", type=Path, help=f"Local official npm archive from {TARBALL_URL}")
    parser.add_argument("adapter", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    build(args.tarball, args.adapter, args.output)

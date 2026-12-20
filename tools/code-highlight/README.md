# PI WEB Android offline Highlight.js asset

Source: official npm `highlight.js@11.12.0` (BSD-3-Clause), precisely the `lib/common.js` entry and its declared closure. This is the version selected by [PI WEB v1.202612.4](https://github.com/jmfederico/pi-web/tree/v1.202612.4), commit `57a48a4b2373682e8ab6f5a01332abaefe7752fb`, `package-lock.json` entry `packages["node_modules/highlight.js"]`. The independent official tarball byte digest matched that lock's SHA-512 SRI before selected members were read. No `npm install`, npm lifecycle scripts, or third-party bundler is necessary. The generated asset wraps original npm sources and a small app-owned adapter; it does not use module lookup outside this bundle at runtime.

Run offline once the pinned archive is available:

```sh
python3 build-highlight-bundle.py highlight.js-11.12.0.tgz highlight-spans-adapter.js .
node --test highlight-spans-adapter.test.cjs
gzip -n -9 -c pi-web-highlight-common-11.12.0.js > ../../app/src/main/assets/highlight/pi-web-highlight-common-11.12.0.js.pack
```

Download source only from the official [versioned npm tarball](https://registry.npmjs.org/highlight.js/-/highlight.js-11.12.0.tgz). The generator verifies the pinned integrity before reading any entry and writes only `pi-web-highlight-common-11.12.0.js` and its byte-for-byte official `BSD-3-Clause-highlight.js.txt`. A reproduction was compared byte-for-byte (also confirming its license), and a modified archive was rejected before output.

| Generated asset | Bytes | SHA-256 |
| --- | ---: | --- |
| `pi-web-highlight-common-11.12.0.js` | 384258 | `ca0a69a3db979f950ecad456835fe3a457a7d53ea85810e1738751c863ddc001` |
| `BSD-3-Clause-highlight.js.txt` | 1514 | `6c081431591d9df696c82dc598fe1423765b8a299b200ed00b281afd0f64c490` |
| Android gzip asset (`.js.pack`) | 102558 | `579297fba5f1c661c988baa28d835229d2b478ca4ad3aea3cd0ef1162e72d9ce` |

The packaged filename ends in `.pack` so the Android asset merger preserves the gzip bytes instead of unpacking and renaming a `.gz` input. Android reads the filename supplied by Gradle's BuildConfig and assembly verifies the final APK entry has the exact committed bytes.

Call `globalThis.piWebHighlightSpans(source, explicitLanguage, fileBasename)` with three data arguments, never an interpolated script body. The optional last argument must be a basename, not a URL, server or workspace path. The adapter returns a JSON **string** containing ordered disjoint neutral UTF-16 triples, or `null` to keep the raw view. Empty `"[]"` means the grammar was known and returned no colored ranges. Grammar selection uses an explicit known language or alias, then basename suffix only when explicit grammar is unknown. A known plaintext alias always suppresses fallback. No autodetection; Mermaid is intentionally not part of this asset.

Tokenizer wraps the pinned library's default emitter, suppresses HTML generation, verifies each text leaf against the unchanged original source and rejects lengths, types, surrogate splits, excessive tokens or malformed trees. Unknown emitter scopes do not introduce an arbitrary output kind. As a packaging precaution, the archive is untrusted before its pinned digest check; as a runtime precaution, every source string is untrusted data. The original library contains DOM-related convenience APIs, but the adapter calls none of them and the Node regression sandbox has no DOM, filesystem/network/Java bridge, Node module loader, or dynamic string code generation. Android must still use a bounded isolated engine, a native payload validator, an evaluation timeout, and scope/lifecycle invalidation. No Android device or engine runtime was tested in this asset-only slice.

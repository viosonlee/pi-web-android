# Local Mermaid assets

The engine comes from the immutable public npm package @jmfederico/pi-web 1.202612.4, the pinned upstream Web baseline. The archive path is package/dist/pi-web-plugins/mermaid/browser/mermaid-engine.js. The matching aggregate .licenses.md under the same directory and the root MIT LICENSE are retained. The engine browser plugin wrapper and arbitrary server plugin code are not included.

The uncompressed 5,428,683-byte engine SHA-256 is fc309232906a08e060b9b445c71e85cf2731050f878482878f529aed35648eb9. The deterministic gzip wrapper is 1,520,917 bytes, SHA-256 2d92b8b8740d2459a1ef3ef59252c91c05e74ef32a892dc6c8b062f0aedf631f. The neutral .pack suffix avoids Android asset processing changing a .gz path. The four HTML, CSS and JavaScript host files are app-owned. The only view of SVG is an inert image. Full APK checks compare each expected asset byte-for-byte.

Desktop Chromium 159 smoke testing used an isolated loopback host with the exact same script and adapted origin literals. Normal flowchart, sequence, and ELK examples decoded as inert images; invalid source did not produce an image. It does not establish Android WebView/provider compatibility; the strict Android device test must run before claiming native compatibility.

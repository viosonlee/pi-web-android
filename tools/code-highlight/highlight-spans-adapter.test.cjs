const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const test = require("node:test");
const vm = require("node:vm");

const asset = fs.readFileSync(path.join(__dirname, "pi-web-highlight-common-11.12.0.js"), "utf8");
const adapter = fs.readFileSync(path.join(__dirname, "highlight-spans-adapter.js"), "utf8");
const options = { codeGeneration: { strings: false, wasm: false } };
const sandbox = vm.createContext(Object.create(null), options);
vm.runInContext(asset, sandbox, { timeout: 1000, filename: "pinned-highlight-common.js" });
const tokenize = sandbox.piWebHighlightSpans;

test("starts without DOM, system modules or network APIs", () => {
    assert.equal(vm.runInContext("typeof document + typeof require + typeof fetch + typeof process", sandbox),
        "undefinedundefinedundefinedundefined");
    assert.equal(tokenize("const x = 1;", "JS Options", null), '[[0,5,"keyword"],[10,11,"number"]]');
});

test("explicit known grammar takes precedence; unknown may fall back to a basename extension", () => {
    assert.equal(tokenize("val x = 1", "  Kotlin extra", "fixture.js"), '[[0,3,"keyword"],[8,9,"number"]]');
    assert.equal(tokenize("const x = 1;", "unrecognized", "fixture.Js"), '[[0,5,"keyword"],[10,11,"number"]]');
    assert.equal(tokenize("const x = 1;", null, "fixture.js"), '[[0,5,"keyword"],[10,11,"number"]]');
    assert.equal(tokenize("const x = 1;", "unrecognized", "fixture"), null);
    assert.equal(tokenize("const x = 1;", "unrecognized", "nested/fixture.js"), null);
    assert.equal(tokenize("const x = 1;", null, null), null); // no autodetect
});

test("explicit plaintext or any known plaintext alias suppresses suffix", () => {
    for (const name of ["plaintext", "TXT", "text"]) {
        assert.equal(tokenize("const x = 1;", name, "fixture.js"), null);
    }
    assert.equal(tokenize("const x = 1;", "unrecognized", "fixture.txt"), null);
});

test("structured output uses exact UTF-16 spans over emoji, Unicode, and CRLF", () => {
    const original = 'const emoji = "😀";\r\n// 注释\r\n';
    const spans = JSON.parse(tokenize(original, "js", null));
    assert.deepEqual(spans, [[0, 5, "keyword"], [14, 18, "string"], [21, 26, "comment"]]);
    assert.deepEqual(spans.map(([start, end]) => original.slice(start, end)), ["const", '"😀"', "// 注释"]);
});

test("plain output, streamed delimiters and markup are treated as source data, never evaluated", () => {
    const sample = '// <img src=x onerror=globalThis.executed=true>\r\nconst x = "safe";';
    const spans = JSON.parse(tokenize(sample, "javascript", null));
    assert.equal(sample.slice(spans[0][0], spans[0][1]), '// <img src=x onerror=globalThis.executed=true>');
    assert.equal(sandbox.executed, undefined);
    assert.equal(tokenize("", "js", null), "[]"); // valid zero spans is not fallback
});

test("bounds source and total span count", () => {
    assert.equal(tokenize("x".repeat(100001), "js", null), null);
    assert.equal(tokenize("const x=1;\n".repeat(5000), "js", null), null);
    assert.equal(tokenize(" ", "js", null), "[]");
    assert.equal(tokenize({}, "js", null), null);
});

test("inconsistent emitter text and split surrogate spans both return raw", () => {
    const fake = vm.createContext(Object.create(null), options);
    vm.runInContext(`
        class FakeEmitter {}
        const js = {}, text = {};
        const highlight = {
            getLanguage(name) { return name === "js" ? js : name === "plaintext" ? text : undefined; },
            configure() {},
            highlight(source) {
                return source === "" ? { _emitter: new FakeEmitter() } :
                    { _emitter: { root: { children: globalThis.fixture } } };
            },
        };
    `, fake);
    vm.runInContext(adapter, fake, { timeout: 1000 });
    fake.fixture = [{ scope: "keyword", children: ["axc"] }];
    assert.equal(fake.piWebHighlightSpans("abc", "js", null), null);
    fake.fixture = [
        { scope: "keyword", children: ["\ud83d"] },
        { scope: "string", children: ["\ude00"] },
    ];
    assert.equal(fake.piWebHighlightSpans("😀", "js", null), null);
});

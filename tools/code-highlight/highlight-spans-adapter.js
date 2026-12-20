// App-owned adapter. Call data only: no DOM, navigation, network or Java objects.
const MAX_SOURCE = 100000;
const MAX_SPANS = 8192;
const MAX_PAYLOAD = 256 * 1024;
const MAX_EMITTER_NODES = 300000;

const directKinds = new Set([
    "keyword", "literal", "number", "string", "comment", "title", "type", "built_in",
    "meta", "variable", "attribute", "regexp", "operator", "tag", "property", "symbol",
    "section", "addition", "deletion",
]);
const equivalentKinds = new Map([
    ["quote", "comment"], ["selector-tag", "keyword"], ["link", "keyword"],
    ["bullet", "number"], ["template-variable", "variable"],
    ["selector-id", "title"], ["selector-class", "title"],
]);

// Keep the exact upstream token-tree emitter, but do not generate an HTML string.
const DefaultEmitter = highlight.highlight("", { language: "plaintext" })._emitter.constructor;
class SpanEmitter extends DefaultEmitter {
    toHTML() { return ""; }
}
highlight.configure({ __emitter: SpanEmitter });

function resolveGrammar(language, fileBasename) {
    if (language != null && (typeof language !== "string" || language.length > 4096)) return undefined;
    if (fileBasename != null && (typeof fileBasename !== "string" || fileBasename.length > 4096 ||
            fileBasename.includes("/") || fileBasename.includes("\\"))) return undefined;
    const named = (language ?? "").trim().split(/\s/u, 1)[0].toLowerCase();
    const suffixStart = fileBasename == null ? -1 : fileBasename.lastIndexOf(".");
    const suffix = suffixStart < 0 ? "" : fileBasename.slice(suffixStart + 1).toLowerCase();
    const candidate = highlight.getLanguage(named) === undefined ? suffix : named;
    const grammar = highlight.getLanguage(candidate);
    return grammar === undefined || grammar === highlight.getLanguage("plaintext") ? undefined : candidate;
}

function isBetweenSurrogates(source, position) {
    const left = source.charCodeAt(position - 1);
    const right = source.charCodeAt(position);
    return left >= 0xd800 && left <= 0xdbff && right >= 0xdc00 && right <= 0xdfff;
}

function collectSpans(source, root) {
    const spans = [];
    const stack = [{ node: root, inherited: undefined }];
    let cursor = 0;
    let visited = 0;
    while (stack.length > 0) {
        if (++visited > MAX_EMITTER_NODES) return null;
        const { node, inherited } = stack.pop();
        if (typeof node === "string") {
            if (!source.startsWith(node, cursor)) return null;
            const end = cursor + node.length;
            if (inherited !== undefined && end > cursor) {
                const last = spans[spans.length - 1];
                if (last !== undefined && last[1] === cursor && last[2] === inherited) {
                    last[1] = end;
                } else {
                    if (spans.length === MAX_SPANS) return null;
                    spans.push([cursor, end, inherited]);
                }
            }
            cursor = end;
            continue;
        }
        if (node === null || typeof node !== "object" || !Array.isArray(node.children)) return null;
        const prefix = typeof node.scope === "string" ? node.scope.split(".", 1)[0] : "";
        const style = directKinds.has(prefix) ? prefix : equivalentKinds.get(prefix) ?? inherited;
        if (stack.length + node.children.length > MAX_EMITTER_NODES - visited) return null;
        for (let index = node.children.length - 1; index >= 0; --index) {
            stack.push({ node: node.children[index], inherited: style });
        }
    }
    if (cursor !== source.length || spans.some(([start, end]) =>
            isBetweenSurrogates(source, start) || isBetweenSurrogates(source, end))) return null;
    const json = JSON.stringify(spans);
    return json.length <= MAX_PAYLOAD ? json : null;
}

// Returns a JSON string for AndroidX JavaScriptEngine, or null for the raw view.
Object.defineProperty(globalThis, "piWebHighlightSpans", {
    value: function piWebHighlightSpans(source, language, fileBasename) {
        if (typeof source !== "string" || source.length > MAX_SOURCE) return null;
        try {
            const selected = resolveGrammar(language, fileBasename);
            if (selected === undefined) return null;
            const result = highlight.highlight(source, { language: selected, ignoreIllegals: true });
            if (result.illegal || result.errorRaised !== undefined) return null;
            return collectSpans(source, result._emitter.root);
        } catch {
            return null;
        }
    },
});

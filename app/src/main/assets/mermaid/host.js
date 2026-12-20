(() => {
  "use strict";
  const image = document.getElementById("diagram");
  const description = document.getElementById("diagram-description");
  const defaultLabel = "Mermaid 图表";
  const label = (value) => typeof value === "string" ? value.slice(0, 1000).trim() : "";
  function updateLabels(titleValue, descriptionValue) {
    image.alt = label(titleValue) || defaultLabel;
    const plain = label(descriptionValue);
    description.textContent = plain;
    if (plain) image.setAttribute("aria-describedby", description.id);
    else image.removeAttribute("aria-describedby");
  }
  const frame = document.createElement("iframe");
  const encoded = new TextEncoder();
  const limit = 2 * 1024 * 1024;
  let ready = false;
  let active = null;
  let status = { state: "boot" };

  function dispatch() {
    if (!ready || !active || status.state !== "waiting") return;
    status = { state: "drawing", id: active.id };
    // The only opaque-origin receiver is the specific app-owned, sandboxed frame.
    frame.contentWindow.postMessage(active, "*");
  }
  function fail(id) {
    if (!active || id !== active.id) return;
    active = null;
    image.removeAttribute("src");
    updateLabels();
    status = { state: "error", id };
  }
  window.addEventListener("message", (event) => {
    if (event.source !== frame.contentWindow || event.origin !== "null" ||
        !event.data || typeof event.data !== "object") return;
    const value = event.data;
    if (value.type === "mermaid-ready") {
      ready = true;
      if (status.state === "boot") status = { state: "idle" };
      dispatch();
      return;
    }
    if (status.state !== "drawing" || !active || value.id !== active.id) return;
    const id = active.id;
    if (value.type === "mermaid-error") { fail(id); return; }
    if (value.type !== "mermaid-rendered") return;
    const w = value.width, h = value.height, svg = value.svg;
    if (!Number.isFinite(w) || !Number.isFinite(h) || w <= 0 || h <= 0 ||
        w > 4096 || h > 4096 || w * h > 4 * 1024 * 1024 ||
        typeof svg !== "string" || svg.length > limit || !/^<svg[\s>]/.test(svg.trimStart()) ||
        encoded.encode(svg).byteLength > limit) {
      fail(id);
      return;
    }
    status = { state: "decoding", id };
    updateLabels(value.title, value.description);
    image.addEventListener("load", () => {
      if (!active || id !== active.id || status.state !== "decoding") return;
      active = null;
      status = { state: "ready", id, width: w, height: h };
    }, { once: true });
    image.addEventListener("error", () => fail(id), { once: true });
    // Never insert SVG into the DOM. It is loaded only as an inert image in a network-denied document.
    try {
      image.src = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(svg);
    } catch (_) {
      fail(id);
    }
  });
  frame.setAttribute("sandbox", "allow-scripts");
  frame.setAttribute("aria-hidden", "true");
  frame.src = "/root/frame.html";
  document.body.appendChild(frame);
  window.offlineDiagram = Object.freeze({
    arm(request) {
      if (active || (status.state !== "idle" && status.state !== "boot") ||
          !request || !Number.isInteger(request.id) || request.id < 1 || request.id > 2147483647 ||
          typeof request.text !== "string" || request.text.length === 0 || request.text.length > 100000 ||
          !Number.isFinite(request.width)) return false;
      active = { type: "mermaid-render", id: request.id, text: request.text,
        width: Math.max(160, Math.min(4096, Math.round(request.width))) };
      status = { state: "waiting", id: request.id };
      dispatch();
      return true;
    },
    snapshot() { return { ...status }; }
  });
})();

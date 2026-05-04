// Coagula content script.
//
// Vanilla JS by design (per PRD §Architecture):
//   * MV3 forbids ES-module content scripts, so this file is loaded as a
//     classic script outside the shadow-cljs build.
//   * Kept tiny. All real logic lives in the service worker.
//
// Responsibilities:
//   1. On document_start, poll for URL changes (SPA navigation).
//   2. Register keyup listeners for keybinds that apply to this URL.
//   3. On match, ask the SW to activate the named template.
//   4. Service the SW's follow-up requests: extract / clipboard / toast.

(() => {
  "use strict";

  const SW = chrome.runtime;

  // ---- Keybind registration ---------------------------------------------

  const bindings = new Map();
  let keyListenerActive = false;

  function keybindOf(event) {
    const parts = [];
    if (event.ctrlKey)  parts.push("ctrl");
    if (event.metaKey)  parts.push("meta");
    if (event.altKey)   parts.push("alt");
    if (event.shiftKey) parts.push("shift");
    parts.push(event.key.toLowerCase());
    return parts.join("+");
  }

  function onKey(event) {
    const k = keybindOf(event);
    const tpl = bindings.get(k);
    if (!tpl) return;
    event.preventDefault();
    SW.sendMessage({ type: "activate", template: tpl });
  }

  async function registerKeybinds() {
    bindings.clear();
    const resp = await SW.sendMessage({ type: "keybinds", url: location.href });
    if (!resp || !Array.isArray(resp)) {
      if (keyListenerActive) {
        window.removeEventListener("keyup", onKey, true);
        keyListenerActive = false;
      }
      return;
    }
    for (const { keybind, templateName } of resp) {
      bindings.set(keybind, templateName);
    }
    if (bindings.size > 0 && !keyListenerActive) {
      window.addEventListener("keyup", onKey, true);
      keyListenerActive = true;
    } else if (bindings.size === 0 && keyListenerActive) {
      window.removeEventListener("keyup", onKey, true);
      keyListenerActive = false;
    }
  }

  // ---- SW -> CS request handlers ----------------------------------------

  function projectElement(el, take) {
    if (!el) return null;
    const tag = take && take[0];
    switch (tag) {
      case "html":  return el.innerHTML;
      case "attr":  return el.getAttribute(take[1]);
      case "prop":  return el[take[1]];
      case "text":
      default:      return el.textContent.trim();
    }
  }

  function handleExtract(msg, sendResponse) {
    const out = {};
    for (const { name, type, val, multi, take } of msg.selectors) {
      try {
        if (type === "current-url") {
          out[name] = location.href;
        } else if (type === "selector") {
          if (multi) {
            out[name] = Array.from(document.querySelectorAll(val))
              .map(el => projectElement(el, take));
          } else {
            out[name] = projectElement(document.querySelector(val), take);
          }
        }
      } catch (e) {
        out[name] = null;
      }
    }
    sendResponse({ results: out });
  }

  async function handleClipboard(msg) {
    try {
      await navigator.clipboard.writeText(msg.text);
    } catch (e) {
      showToast("Clipboard write failed: " + e.message, "error");
    }
  }

  function showToast(text, variant) {
    const el = document.createElement("div");
    el.textContent = text;
    Object.assign(el.style, {
      position:      "fixed",
      bottom:        "20px",
      right:         "20px",
      padding:       "12px 16px",
      borderRadius:  "6px",
      fontFamily:    "system-ui, sans-serif",
      fontSize:      "14px",
      color:         "white",
      background:    variant === "error" ? "#c0392b" : "#27ae60",
      boxShadow:     "0 2px 8px rgba(0,0,0,0.2)",
      zIndex:        2147483647,
      pointerEvents: "none",
    });
    document.documentElement.appendChild(el);
    setTimeout(() => el.remove(), 2000);
  }

  SW.onMessage.addListener((msg, _sender, sendResponse) => {
    switch (msg && msg.type) {
      case "extract":   handleExtract(msg, sendResponse); return true;
      case "clipboard": handleClipboard(msg);             return false;
      case "toast":     showToast(msg.text, msg.variant); return false;
      default:                                            return false;
    }
  });

  // ---- URL change via polling -------------------------------------------

  function onUrlChange(callback) {
    let currentUrl = location.href;

    function check() {
      const next = location.href;
      if (next !== currentUrl) {
        currentUrl = next;
        callback(next);
      }
    }

    // Instant response for hash changes and back/forward
    window.addEventListener("popstate",   check);
    window.addEventListener("hashchange", check);

    // Catch pushState/replaceState SPA navigation
    setInterval(check, 500);
  }

  // ---- Boot -------------------------------------------------------------

  onUrlChange((newUrl) => {
    registerKeybinds().catch(err =>
      console.warn("[coagula] keybind re-registration failed:", err)
    );
  });

  registerKeybinds().catch(err =>
    console.warn("[coagula] keybind registration failed:", err)
  );

})();

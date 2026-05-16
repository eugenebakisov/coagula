// Coagula content script.
//
// Vanilla JS by design (per PRD §Architecture):
//   * MV3 forbids ES-module content scripts, so this file is loaded as a
//     classic script outside the shadow-cljs build.
//   * Kept tiny. All real logic lives in the service worker.

(() => {
  "use strict";

  const SW = chrome.runtime;

  // ---- Keybind registration ---------------------------------------------

  const bindings = new Map(); // keybind -> flowName
  let keyListenerActive = false;
  let chordState = [];
  let chordTimer = null;

  function keybindOf(event) {
    // Only process actual keys, not solitary modifiers
    if (["Control", "Shift", "Alt", "Meta"].includes(event.key)) return null;

    const parts = [];
    if (event.ctrlKey)  parts.push("ctrl");
    if (event.metaKey)  parts.push("meta");
    if (event.altKey)   parts.push("alt");
    if (event.shiftKey) parts.push("shift");
    parts.push(event.key.toLowerCase());
    return parts.join("+");
  }

  function resetChord() {
    chordState = [];
    if (chordTimer) {
      clearTimeout(chordTimer);
      chordTimer = null;
    }
  }

  function onKey(event) {
    const k = keybindOf(event);
    if (!k) return;

    chordState.push(k);
    const currentStr = chordState.join(" ");

    let exactMatch = null;
    let isPrefix = false;

    for (const bindStr of bindings.keys()) {
      if (bindStr === currentStr) {
        exactMatch = bindStr;
        break;
      } else if (bindStr.startsWith(currentStr + " ")) {
        isPrefix = true;
      }
    }

    if (exactMatch) {
      event.preventDefault();
      const flows = bindings.get(exactMatch);
      resetChord();
      SW.sendMessage({ type: "activate", flows: flows });
    } else if (isPrefix) {
      event.preventDefault();
      if (chordTimer) clearTimeout(chordTimer);
      chordTimer = setTimeout(resetChord, 1000);
    } else {
      // Check if the single key itself is a match/prefix (restarting the chord)
      resetChord();
      chordState.push(k);
      const newStr = k;
      for (const bindStr of bindings.keys()) {
        if (bindStr === newStr) {
          event.preventDefault();
          const flows = bindings.get(newStr);
          resetChord();
          SW.sendMessage({ type: "activate", flows: flows });
          return;
        } else if (bindStr.startsWith(newStr + " ")) {
          event.preventDefault();
          chordTimer = setTimeout(resetChord, 1000);
          return;
        }
      }
      resetChord();
    }
  }

  async function registerKeybinds() {
    bindings.clear();
    resetChord();
    
    // We send {type: "keybinds"} but SW will return [{keybind, flowName}] now
    const resp = await SW.sendMessage({ type: "keybinds", url: location.href });
    
    if (!resp || !Array.isArray(resp)) {
      if (keyListenerActive) {
        window.removeEventListener("keydown", onKey, true);
        keyListenerActive = false;
      }
      return;
    }
    for (const { keybind, flowName } of resp) {
      if (!bindings.has(keybind)) {
        bindings.set(keybind, []);
      }
      bindings.get(keybind).push(flowName);
    }
    if (bindings.size > 0 && !keyListenerActive) {
      // Use keydown instead of keyup for better modifier handling
      window.addEventListener("keydown", onKey, true);
      keyListenerActive = true;
    } else if (bindings.size === 0 && keyListenerActive) {
      window.removeEventListener("keydown", onKey, true);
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

  function showModalPrompt(name, promptText, defaultVal, description) {
    return new Promise((resolve) => {
      const overlay = document.createElement("div");
      Object.assign(overlay.style, {
        position: "fixed", top: "0", left: "0", width: "100%", height: "100%",
        background: "rgba(0,0,0,0.5)", zIndex: 2147483647,
        display: "flex", alignItems: "center", justifyContent: "center"
      });

      const dialog = document.createElement("div");
      Object.assign(dialog.style, {
        background: "white", padding: "20px", borderRadius: "8px",
        boxShadow: "0 4px 12px rgba(0,0,0,0.15)", width: "300px",
        fontFamily: "system-ui, sans-serif", color: "#333"
      });

      const label = document.createElement("div");
      label.textContent = name;
      label.style.fontWeight = "bold";
      label.style.marginBottom = "8px";

      const desc = document.createElement("div");
      desc.textContent = promptText + (description ? ` (${description})` : "");
      desc.style.fontSize = "12px";
      desc.style.color = "#666";
      desc.style.marginBottom = "12px";

      const input = document.createElement("input");
      input.type = "text";
      input.value = defaultVal || "";
      Object.assign(input.style, {
        width: "100%", padding: "8px", boxSizing: "border-box",
        border: "1px solid #ccc", borderRadius: "4px", marginBottom: "16px"
      });

      const btnRow = document.createElement("div");
      btnRow.style.display = "flex";
      btnRow.style.justifyContent = "flex-end";
      btnRow.style.gap = "8px";

      const cancelBtn = document.createElement("button");
      cancelBtn.textContent = "Cancel";
      cancelBtn.onclick = () => { overlay.remove(); resolve(null); };

      const okBtn = document.createElement("button");
      okBtn.textContent = "OK";
      okBtn.style.fontWeight = "bold";
      okBtn.onclick = () => { overlay.remove(); resolve(input.value); };

      input.onkeydown = (e) => {
        if (e.key === "Enter") { e.preventDefault(); okBtn.click(); }
        if (e.key === "Escape") { e.preventDefault(); cancelBtn.click(); }
      };

      btnRow.append(cancelBtn, okBtn);
      dialog.append(label, desc, input, btnRow);
      overlay.appendChild(dialog);
      document.body.appendChild(overlay);
      input.focus();
    });
  }

  async function handleExtract(msg, sendResponse) {
    const out = {};
    for (const inputDef of msg.inputs) {
      const { name, type, val, multi, take, default: defVal, description } = inputDef;
      try {
        if (type === "url") {
          out[name] = location.href;
        } else if (type === "css") {
          if (multi) {
            out[name] = Array.from(document.querySelectorAll(val))
              .map(el => projectElement(el, take));
          } else {
            out[name] = projectElement(document.querySelector(val), take);
          }
        } else if (type === "static") {
          out[name] = val;
        } else if (type === "clipboard") {
          try {
            out[name] = await navigator.clipboard.readText();
          } catch (clipErr) {
            // Fallback for when document lacks focus (e.g., popup is open)
            try {
              const textarea = document.createElement("textarea");
              textarea.style.position = "fixed";
              textarea.style.opacity = "0";
              document.body.appendChild(textarea);
              textarea.select();
              const success = document.execCommand("paste");
              const text = textarea.value;
              document.body.removeChild(textarea);
              if (!success) throw new Error("execCommand('paste') failed");
              out[name] = text;
            } catch (fallbackErr) {
              console.warn("[coagula] clipboard read failed:", clipErr, fallbackErr);
              out[name] = null;
            }
          }
        } else if (type === "modal") {
          const result = await showModalPrompt(name, val, defVal, description);
          out[name] = result;
        }
      } catch (e) {
        console.warn("[coagula] extract error for", name, e);
        out[name] = null;
      }
    }
    sendResponse({ results: out });
  }

  async function handleClipboard(msg) {
    try {
      await navigator.clipboard.writeText(msg.text);
    } catch (e) {
      // Fallback for when document lacks focus (e.g., popup is open)
      try {
        const textarea = document.createElement("textarea");
        textarea.value = msg.text;
        // Avoid scrolling to bottom
        textarea.style.position = "fixed";
        textarea.style.opacity = "0";
        document.body.appendChild(textarea);
        textarea.select();
        const success = document.execCommand("copy");
        document.body.removeChild(textarea);
        if (!success) throw new Error("execCommand failed");
      } catch (fallbackErr) {
        showToast("Clipboard write failed: " + e.message, "error");
      }
    }
  }

  function handleFill(msg) {
    const el = document.querySelector(msg.css);
    if (!el) {
      showToast("Element not found: " + msg.css, "error");
      return;
    }
    if (el.type === "checkbox" || el.type === "radio") {
      el.checked = !!msg.text;
    } else if (el.tagName === "SELECT" || el.tagName === "INPUT" || el.tagName === "TEXTAREA") {
      el.value = msg.text || "";
    } else {
      el.textContent = msg.text || "";
    }
    // Trigger events so the page knows it changed
    el.dispatchEvent(new Event("input", { bubbles: true }));
    el.dispatchEvent(new Event("change", { bubbles: true }));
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
      whiteSpace:    "pre-wrap"
    });
    document.documentElement.appendChild(el);
    setTimeout(() => el.remove(), 2000);
  }

  SW.onMessage.addListener((msg, _sender, sendResponse) => {
    switch (msg && msg.type) {
      case "extract":   
        // We use .then because handleExtract is async
        handleExtract(msg, sendResponse); 
        return true; 
      case "clipboard": handleClipboard(msg);             return false;
      case "toast":     showToast(msg.text, msg.variant); return false;
      case "fill":      handleFill(msg);                  return false;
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

  // ---- Re-register keybinds when config changes in storage -------------

  chrome.storage.onChanged.addListener((changes, area) => {
    if (area === "local" && changes.grimoire) {
      registerKeybinds().catch(err =>
        console.warn("[coagula] keybind refresh after config change failed:", err)
      );
    }
  });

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

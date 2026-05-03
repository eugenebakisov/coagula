# Coagula -- PRD (MVP)

> *Solve et coagula* -- dissolve and coagulate. A browser extension that dissolves web pages into their constituent parts and coagulates them into actionable messages.

## Problem Statement

Engineers repeatedly perform mundane, formulaic communication tasks triggered by web pages: requesting PR reviews, asking InfoSec for approvals, notifying service approvers about releases. Each time, the engineer manually reads a page (e.g., an GitHub PR), copies relevant fields (title, URL, author, reviewers), and assembles a formatted message to paste into a messenger or comment field. This is tedious, error-prone, and interrupts flow.

## Solution

Coagula is a Chrome extension that automates the extract-template-copy loop. The user configures extraction rules and message templates per URL pattern in an EDN config file (`grimoire.edn`). When the user visits a matching page and presses a keybind, the extension extracts data from the DOM, renders it through a Selmer template, copies the result to the clipboard, and shows a confirmation toast. The entire interaction takes under a second.

## User Stories

1. As an engineer, I want to press a keybind on an GitHub PR page and get a formatted review-request message in my clipboard, so that I can paste it into Messenger without manually assembling the message.
2. As an engineer, I want to define multiple templates for the same page (e.g., review request, release approval), each with its own keybind, so that I can produce different messages from the same page.
3. As an engineer, I want to extract multiple DOM elements from a page (title, URL, author, list of reviewers), so that my templates have access to all relevant data.
4. As an engineer, I want to extract lists of values (e.g., all reviewer names) from repeated DOM elements, so that I can iterate over them in a template.
5. As an engineer, I want to use Selmer (Jinja-like) syntax in templates, including conditionals and loops, so that I can handle optional fields and lists gracefully.
6. As an engineer, I want the extension to automatically detect which template keys are required (unguarded `{{key}}`) vs optional (inside `{% if key %}`), so that I don't have to maintain a separate schema.
7. As an engineer, I want to see an error toast with a clear message when a required extraction fails (e.g., DOM structure changed), so that I know something broke instead of getting a silently wrong message.
8. As an engineer, I want to see a success toast when the message is copied to clipboard, so that I have confidence the keybind worked.
9. As an engineer, I want to write my config in EDN format in my preferred text editor, so that I can use paredit and familiar tooling.
10. As an engineer, I want to import a `grimoire.edn` file into the extension, so that my config is loaded and active.
11. As an engineer, I want to export my current config as a `grimoire.edn` file, so that I can share it with teammates or back it up.
12. As a team lead, I want to share a `grimoire.edn` file with my team (e.g., checked into a repo), so that everyone has the same templates for our standard workflows.
13. As an engineer, I want the extension to only register keybinds on pages that match a configured URL pattern, so that my keybinds don't interfere with other pages.
14. As an engineer, I want the content script to be lightweight (vanilla JS, no framework), so that page performance is not affected.
15. As an engineer, I want to run a test-run of a template on the current page, so that I can see the extraction results and rendered output without copying to clipboard.
16. As an engineer, I want to use the current page URL as an extracted value (`:source :current-url`), so that I can include page links in templates without a CSS selector.
17. As an engineer, I want URL patterns to support wildcards (e.g., `https://github.com/eugenebakisov/coagula/pulls/*`), so that one formula covers all PR pages.
18. As an engineer, I want the extension to work on any page without requiring special permissions per-site, so that setup is minimal.

## Implementation Decisions

### Architecture

- **Chrome Manifest V3** extension.
- **Two execution contexts:**
  - **Content script:** ~15 lines of vanilla JavaScript, statically injected on all `http/https` pages via manifest `content_scripts`. Responsible for DOM extraction, keybind listening, clipboard write, and toast display. Communicates with the service worker via `chrome.runtime.sendMessage` / `chrome.runtime.onMessage`.
  - **Service worker:** All application logic in ClojureScript, compiled via shadow-cljs. Handles URL matching, pipeline orchestration, Selmer rendering, config management.
- **No popup or options page in MVP.** Config is managed via EDN file import/export.
- Content scripts cannot be ES modules in MV3. The content script is a standalone `.js` file outside the shadow-cljs build.

### Modules

1. **Content Script** (`content.js`, vanilla JS)
   - On `document_idle`: sends `{type: "keybinds", url: location.href}` to SW.
   - SW responds with a list of `{keybind, templateName}` pairs (or empty).
   - Registers `keyup` listeners only for returned keybinds.
   - On keybind match: sends `{type: "activate", template: templateName}` to SW.
   - Handles `{type: "extract", selectors: [...]}` messages: runs `querySelector`/`querySelectorAll`, responds with key-value map.
   - Handles `{type: "clipboard", text: "..."}` messages: writes to `navigator.clipboard`.
   - Handles `{type: "toast", text: "...", variant: "success"|"error"}` messages: injects a fixed-position div with inline styles, removes after 2 seconds.

2. **Pipeline Orchestrator** (ClojureScript)
   - Entry point for the extraction-render-output flow.
   - On "activate" message: looks up the page config for the sender tab's URL, finds the named template.
   - Sends extraction request to content script with the page's selector descriptors.
   - Receives extraction results.
   - Passes results to the Template Engine for validation and rendering.
   - On success: sends clipboard + success toast messages to content script.
   - On failure (missing required key): sends error toast message with details of what is missing.

3. **Config Manager** (ClojureScript)
   - Reads/writes `grimoire.edn` config to/from `chrome.storage.local`.
   - Provides import (load EDN string, parse, validate, store) and export (read from storage, serialize to EDN string) functions.
   - Provides keybind lookup: given a URL, returns the list of `{keybind, templateName}` for matching pages.
   - Config is loaded once at SW startup and cached in an atom. Import triggers a reload.

4. **Template Engine** (ClojureScript)
   - Wraps Selmer for template rendering.
   - Parses templates to extract all referenced variable names.
   - Infers required vs optional: variables used in top-level template body are required; variables only inside `{% if %}` blocks are optional.
   - Validates extraction results against inferred requirements before rendering.
   - Returns either `{:ok rendered-string}` or `{:error {:missing [:key1 :key2]}}`.

5. **URL Matcher** (ClojureScript)
   - Matches a URL string against glob-style patterns (e.g., `https://example.com/review/*`).
   - Returns the first matching page config, or nil.
   - Patterns support `*` (single path segment) and `**` (multiple segments) wildcards.

### Config Format

EDN file named `grimoire.edn`. Canonical structure:

```clojure
{:pages
 [{:pattern "https://github.com/eugenebakisov/coagula/pulls/*"
   :extractions
   {:pr-title   {:selector "h2.review-title"}
    :pr-url     {:source :current-url}
    :author     {:selector ".author-name"}
    :reviewers  {:selector ".reviewer-name" :multi true}}
   :templates
   [{:name    :review-request
     :keybind "ctrl+shift+1"
     :body    "Review {{pr-title}} by {{author}}: {{pr-url}}{% if reviewers %}\nReviewers: {% for r in reviewers %}@{{r}} {% endfor %}{% endif %}"}
    {:name    :release-approval
     :keybind "ctrl+shift+2"
     :body    "Please approve release: {{pr-title}} {{pr-url}}"}]}]}
```

Extraction descriptor types:
- `{:selector "css-selector"}` -- `document.querySelector(sel).textContent`
- `{:selector "css-selector" :multi true}` -- `document.querySelectorAll(sel)`, returns list of strings
- `{:source :current-url}` -- `document.location.href`

### Build Tooling

- **shadow-cljs** with `:target :esm`, `:runtime :custom` (no REPL injection).
- Single build target for MVP: one `:sw` module.
- Content script is a static JS file, not part of the CLJS build.
- Hot-reload via `shadow-cljs watch` for development.

### Message Protocol (Content Script <-> Service Worker)

| Direction | Type | Payload | Response |
|-----------|------|---------|----------|
| CS -> SW | `keybinds` | `{url}` | `[{keybind, templateName}]` |
| CS -> SW | `activate` | `{template}` | -- (SW initiates extraction) |
| SW -> CS | `extract` | `{selectors: [{name, type, val, multi?}]}` | `{results: {name: value}}` |
| SW -> CS | `clipboard` | `{text}` | -- |
| SW -> CS | `toast` | `{text, variant}` | -- |

### Extensibility Path (Post-MVP)

- Tagged EDN literals for future transform nodes (`#coagula/pipe [...]`, `#coagula/regex "..."`)
- DAG evaluation for transforms: topological sort, interior nodes depend on upstream values
- Additional output targets (input field injection, API calls, local storage)
- Popup UI with built-in config editor and live preview
- URL-based config sync (fetch `grimoire.edn` from a remote URL)
- Firefox support via browser API abstraction
- Local MCP-like server for exposing the knowledge base to CLI/IDE tools
- BNF grammar transforms for recursive DOM structures (via instaparse)

## Testing Decisions

All ClojureScript modules will be tested. Tests should verify external behavior through module interfaces, not implementation details.

### Pipeline Orchestrator
- Given a page config and extraction results, verify the correct message flow (extract -> validate -> render -> output).
- Given missing required extraction keys, verify error is produced with correct missing key names.
- Given a URL that matches no pattern, verify no extraction is attempted.

### Config Manager
- Given a valid EDN string, verify it parses and stores correctly.
- Given an invalid EDN string, verify a meaningful error is returned.
- Given a stored config and a URL, verify correct keybind list is returned.
- Given a URL matching no patterns, verify empty keybind list.
- Verify export produces valid EDN that round-trips through import.

### Template Engine
- Given a template and a complete extraction map, verify correct Selmer rendering.
- Given a template with unguarded `{{key}}` and missing key in extraction, verify error with missing key name.
- Given a template with `{% if key %}` guarded usage and missing key, verify successful render (key omitted).
- Given a template with both required and optional keys, verify correct classification.
- Given a template with loops (`{% for %}`), verify list values render correctly.

### URL Matcher
- Given exact URL and exact pattern, verify match.
- Given URL and wildcard pattern (`*`), verify single-segment match.
- Given URL and double-wildcard pattern (`**`), verify multi-segment match.
- Given URL and non-matching pattern, verify nil.
- Given multiple page configs, verify first match is returned.
- Edge cases: trailing slashes, query parameters, fragments.

## Out of Scope

The following are explicitly out of scope for the MVP and are parked for future iterations:

- **Transform/transmutation nodes** -- no post-extraction data transformation. Selmer receives raw extracted strings/lists.
- **BNF/grammar-based parsing** -- no recursive parsing of extracted values.
- **Popup or options page UI** -- config is managed via EDN file import/export only.
- **Built-in config editor with live preview** -- no reactive preview of templates.
- **Direct input field injection** -- output is clipboard only.
- **API call output targets** -- no HTTP requests triggered by templates.
- **URL-based config sync** -- no remote grimoire fetching.
- **Firefox support** -- Chrome only.
- **Custom Chromium build for REPL** -- development uses shadow-cljs hot-reload only.
- **Local MCP-like server** -- no external tool integration.
- **Configurable toast/notification preferences** -- hardcoded toast behavior.
- **Chrome `commands` API integration** -- keybinds are handled entirely in the content script.
- **Cross-page data caching / knowledge base** -- no extraction results persist across page navigations.
- **Clipboard-to-template deconstruction (monoid composition)** -- no parsing clipboard content to merge with template values.
- **WebRequest interceptors** -- no network-level data extraction.

## Further Notes

### Naming Conventions
- **Coagula** -- the extension name, from the alchemical principle *solve et coagula* (dissolve and recombine).
- **`grimoire.edn`** -- the config file, named after the alchemist's book of formulas.
- **`:pages`** -- the top-level config key grouping URL patterns with their extractions and templates.
- All keys within pages use plain technical terminology: `:pattern`, `:extractions`, `:selector`, `:templates`, `:keybind`, `:body`, etc.

### Prototype Reference
- A working JavaScript prototype exists at `~/repos/Simplest-Chrome-Extension/exTractor/`. It implements the full extract-BNF-template-clipboard pipeline in ~100 lines of JS, targeting GitHub PR pages. The ClojureScript rewrite should port this pipeline's behavior while introducing the configurable grimoire system.
- A shadow-cljs extension scaffold exists at `~/repos/chrome-ext-v3/`. Its `shadow-cljs.edn` configuration (`:target :esm`, `:modules` with `:shared`) is the reference for the build setup, though the new project will start fresh.

### Key Architectural Principle
The extension's power comes from composable data, not from escape hatches to arbitrary code. Every feature (extractions, templates, future transforms) is expressed as serializable EDN that any user on stock Chrome can import and run. This is the core extensibility story and must not be compromised.

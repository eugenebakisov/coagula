# Coagula -- PRD

> *Solve et coagula* -- dissolve and coagulate. A browser extension that dissolves web pages into their constituent parts and coagulates them into actionable messages.

## Problem Statement

Engineers repeatedly perform mundane, formulaic communication tasks triggered by web pages: requesting PR reviews, asking InfoSec for approvals, notifying service approvers about releases. Each time, the engineer manually reads a page (e.g., an GitHub PR), copies relevant fields (title, URL, author, reviewers), and assembles a formatted message to paste into a messenger or comment field. This is tedious, error-prone, and interrupts flow.

## Solution

Coagula is a Chrome extension that automates the extract-transform-output loop. The user configures data pipelines ("flows") per URL pattern in an EDN config file (`grimoire.edn`). When the user visits a matching page and triggers a flow (via keybind or chord), the extension extracts data (from DOM, URL, modal inputs, clipboard, or static values), reshapes it via transformations (lookup, dedupe, join, replace, split, regex), renders it through a simple template, and outputs the result (to clipboard, toast, or smart-filling an input field).

## User Stories

1. As an engineer, I want to press a keybind on an GitHub PR page and get a formatted review-request message in my clipboard, so that I can paste it into Messenger.
2. As an engineer, I want to define multiple flows for the same page, each with its own keybind/chord, so that I can produce different messages from the same page.
3. As an engineer, I want to extract multiple DOM elements from a page (title, author, reviewers), so that my flows have access to all relevant data.
4. As an engineer, I want to apply transformations like lookup maps (e.g. mapping a service name to a team name or emoji), regex extraction with named groups, array deduplication, and string replacement before rendering templates, so that my templates stay simple while the data is properly formatted.
5. As an engineer, I want to trigger a flow and be prompted with a modal input dialog to type a missing piece of information (like a service name), so that my flow can use it.
6. As an engineer, I want to fill input fields on the page (like a JIRA summary or description) automatically as the output of a flow, so that I can automate form-filling.
7. As an engineer, I want to build accumulating flows that read from the clipboard as input, extract from the page, and write the combined result back to the clipboard.
8. As an engineer, I want the extension to automatically detect which template keys are required (unguarded `{{key}}`) vs optional (inside `{% if key %}`), so that I get clear errors when required data is missing.
9. As an engineer, I want to write my config in EDN format in my preferred text editor, so that I can use paredit and familiar tooling.
10. As an engineer, I want the content script to be lightweight, so that page performance is not affected.
11. As an engineer, I want to run a test-run of a flow on the current page, so that I can see the preview without taking action.

## Implementation Decisions

### Architecture

- **Chrome Manifest V3** extension.
- **Data Pipeline Model**: Everything is a data flow. The config is structured as Pages -> Shared Inputs/Transforms -> Flows -> Flow-specific Inputs/Transforms -> Outputs.
- **Topological Sort**: Transforms form a DAG and are automatically sorted by dependency order based on the context keys they read and write.
- **Key-as-Type Config Syntax**: The schema uses a concise syntax where the type of an input/transform/output is inferred from its primary key (e.g. `{:css ".title"}` instead of `{:type :css :selector ".title"}`), which is normalized internally for clean dispatch.
- **Auto-mapping Arrays**: If a transform (like `:lookup` or `:regex`) receives an array of values, it automatically maps over each element, producing an array of results.
- **Two execution contexts:**
  - **Content script:** Vanilla JavaScript, injected on all `http/https` pages. Handles DOM extraction, keybind/chord listening, clipboard read/write, modal prompts, input-field filling, and toast display.
  - **Service worker:** ClojureScript. Handles URL matching, pipeline orchestration (DAG evaluation), transformations, template rendering, and config management.
- **Popup UI**: Built with Replicant. Provides a textarea to edit EDN, validates it via Malli, and shows a live "Try-it" preview of all flows matching the current tab.

### Modules

1. **Content Script** (`content.js`, vanilla JS)
   - Registers keybinds/chords on page load and SPA navigations.
   - On trigger match: sends `{type: "activate", flow: flowName}` to SW.
   - Handles `{type: "extract", inputs: [...]}`: runs DOM queries, reads clipboard, prompts modals.
   - Handles output effects: `clipboard`, `toast`, `fill` (smart-filling inputs, textareas, checkboxes).

2. **Pipeline Orchestrator** (ClojureScript)
   - Merges page-level and flow-level inputs/transforms (flow overrides page on key collision).
   - Requests extraction from content script.
   - Evaluates the transformation DAG via topological sort.
   - Sends output directives back to content script.

3. **Config Manager & Schema** (ClojureScript)
   - Validates the concise EDN format using Malli.
   - Normalizes key-as-type syntax into explicit `{:type ...}` maps internally.
   - Persists to `chrome.storage.local`.

4. **Template Engine** (ClojureScript)
   - A minimal custom engine. Does NOT use Selmer/NPM dependencies to keep the bundle size small.
   - Supports `{{var}}`, `{% if var %}`, and `{% else %}`.
   - Logic, loops, and pattern matching are handled strictly by the Transformation layer, not the template language.

5. **URL Matcher** (ClojureScript)
   - Matches a URL string against glob-style patterns.

### Config Format

The canonical structure uses the concise "key-as-type" syntax.

```clojure
{:pages
 [{:url "https://github.com/**/pull/*"

   ;; Page-level: inherited by all flows on this page
   :inputs
   {:pr-title {:css ".gh-header-title .js-issue-title"}
    :status   {:css ".State"}
    :url      {:url :current}}

   :transforms
   {:emoji {:lookup :status
            :map {"Open" "🟢" "Closed" "🔴" "Merged" "🟣"}
            :default "❓"}}

   :flows
   [{:name    :copy-summary
     :trigger {:keybind "ctrl+shift+1"}

     ;; Flow-level: overrides page-level on collision
     :inputs
     {:reviewers {:css ".reviewer-login" :multi true}}

     :transforms
     {:unique-reviewers {:dedupe :reviewers}
      :reviewer-list    {:join :unique-reviewers :separator ", "}
      :result           {:template "{{ emoji }} {{ pr-title }}\nReviewers: {{ reviewer-list }}\n{{ url }}"}}

     :outputs
     [{:clipboard :result}
      {:toast :result}]}

    {:name    :parse-and-fill
     :trigger {:keybind "ctrl+shift+2"}

     :inputs
     {:branch {:css ".head-ref"}
      :service {:modal "Service name?" :default "core"}}

     :transforms
     {:parts   {:regex :branch :pattern "(?<team>\\w+)/(?<ticket>\\w+-\\d+)-(?<desc>.+)"}
      :clean   {:replace :desc :pattern "-" :with " "}
      :result  {:template "{{ ticket }}: {{ clean }} ({{service}})"}}

     :outputs
     [{:fill :result :css "#jira-summary"}]}]}]}
```

#### Input Types
- `{:css ".x"}` -> DOM text, single element
- `{:css ".x" :multi true}` -> Array of DOM text
- `{:css ".x" :take [:prop "href"]}` -> DOM property/attribute
- `{:url :current}` -> Current page URL
- `{:modal "Prompt?" :default "val"}` -> User input via dialog
- `{:clipboard :read}` -> Read from clipboard
- `{:static "value"}` -> Constant value

#### Transform Types
- `{:regex :input-key :pattern "(?<g>...)"}` -> Matches regex. Key holds full match, named groups flatten into context.
- `{:lookup :input-key :map {...} :default "?"}` -> Maps values via dictionary.
- `{:dedupe :input-key}` -> Removes duplicates from an array.
- `{:join :input-key :separator "," :prefix "-"}` -> Joins an array into a string.
- `{:replace :input-key :pattern "..." :with "..."}` -> Regex substitution.
- `{:split :input-key :separator ","}` -> Splits a string into an array.
- `{:template "..."}` -> Renders a template string using the context.

#### Output Types
- `{:clipboard :result-key}` -> Copies context value to clipboard.
- `{:toast :result-key}` -> Shows context value in a toast.
- `{:fill :result-key :css "#el"}` -> Smart-fills the target element (input, textarea, checkbox).

### Execution Model
- **One-shot**: Flows are triggered by user action (keybind or chord). Reactivity (e.g. storage listeners) is deferred to post-MVP, but the architecture is designed to accommodate it.
- **DAG Evaluation**: Transforms declare their inputs (`:input`, `:lookup` value, regex source, template vars). The orchestrator topologically sorts them. Cycles result in errors.
- **Array Auto-mapping**: If a scalar transform (like `:lookup` or `:regex`) receives an array of values, it automatically maps over each element. Regex groups become arrays of strings.

### Out of Scope (Parked)
- Reactive/Event-driven triggers (local storage watch, DOM mutation).
- Full template engines (Selmer/Nunjucks).
- URL-based config sync.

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

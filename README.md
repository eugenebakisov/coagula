# Coagula

> *Solve et coagula* -- a Chrome extension that dissolves web pages into actionable messages.

See [PRD.md](./PRD.md) for the product spec.

## Layout

```
ext/                 packed Chrome extension (this is what you load)
  manifest.json      MV3 manifest
  content.js         vanilla-JS content script (~150 lines, no build)
  js/                shadow-cljs output for the :ext build (gitignored)
dev/                 dev harness page (loaded as a normal browser tab)
  index.html
  js/                shadow-cljs output for the :dev build (gitignored)
src/
  main/coagula/      service-worker logic; shared between :ext and :dev
  dev/coagula/       chrome.* mocks + dev entry point
  test/coagula/      cljs.test suites
```

## Builds, one source tree

MV3 service workers cannot `eval()`, so a live REPL inside an MV3 extension is impossible. Instead we compile the same source three ways:

| Build       | Where it runs                                | REPL? |
|-------------|----------------------------------------------|-------|
| `:ext`      | the actual Chrome extension (MV3)            | no    |
| `:dev`      | a normal browser tab on `:9630`              | **yes** |
| `:test`     | node-test runner                             | n/a   |

The `:dev` build wraps `coagula.*` with in-memory mocks of `chrome.storage`, `chrome.runtime`, and `chrome.tabs`, and loads them on `dev/index.html`. Because that page has ordinary web CSP, `eval` works and shadow-cljs gives you the standard interactive workflow.

The `:ext` build still gets shadow-cljs **hot reload** (file save -> module re-fetch), which does not require eval and works fine inside MV3.

## Setup

```bash
npm install
npx shadow-cljs watch ext dev   # both builds, single watcher
```

Then in two more places:

1. **REPL** -- connect your editor to nREPL on port 9000, then evaluate `(shadow.cljs.devtools.api/repl :dev)`. Open <http://localhost:9630> -- forms now eval in that tab.
2. **Extension** -- in Chrome, go to `chrome://extensions`, enable Developer Mode, "Load unpacked", point at `./ext`. After each rebuild click the reload icon on the extension card.

## Tests

```bash
npm test                 # one-shot: compile :test and run on node
npx shadow-cljs watch test
```

## Build for release

```bash
npx shadow-cljs release ext
```

Then zip up `ext/` for upload.

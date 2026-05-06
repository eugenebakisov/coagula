# Questions

These are the remaining design questions to address later or as the implementation evolves:

1. **Reactivity**: We've deferred reactive triggers (local storage, DOM mutations, cross-pipeline chaining) for the MVP. When we reintroduce them, we will need to handle SPAs gracefully, as navigation might disrupt a flow midway. Also need to define lifecycle for persistent event listeners.
2. **Triggers Logic**: MVP supports simple `{:keybind "..."}` (which supports chords as space-separated strings). Future support for logical operators (`{:and [{:keybind "..."} {:css ".btn"}]}`) is deferred.
3. **Clipboard Output**: We've specified `{:clipboard :read}` input and `{:clipboard :write}` output. Reading requires a user gesture or `"clipboardRead"` permission in MV3. If gesture timeouts become an issue, we'll need to figure out permission handling.
4. **Toast Output Formatting**: The `{:toast :key}` output is simple right now, but might need variants later (`{:toast :key :variant :error}`).
5. **Modal UI**: MVP specifies injecting a small modal in the DOM for `{:modal "Prompt"}` inputs. We'll need to ensure its CSS doesn't clash drastically with the host page while maintaining a minimal bundle footprint.
6. **More Transforms**: We've included the core transforms. Expect to add more (e.g., lowercase/uppercase, arithmetic) as use cases expand.

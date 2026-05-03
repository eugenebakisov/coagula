(ns coagula.dev-entry
  "Entry point for the :dev shadow-cljs build.

   Boots the service worker the same way `coagula.sw/init` would, but on
   top of the chrome.* mocks loaded by `coagula.chrome-mocks`. From here
   you have a full REPL into the running SW: redefine functions, inspect
   atoms, call `coagula.pipeline/handle-results` directly, etc."
  (:require [coagula.chrome-mocks :as mocks]
            [coagula.config       :as config]
            [coagula.sw           :as sw]))

(defn ^:dev/after-load reload! []
  (js/console.log "[coagula:dev] reloaded"))

(defn init []
  (sw/init)
  (js/console.log "[coagula:dev] booted; @config/state =" (clj->js @config/state))
  (js/console.log "[coagula:dev] @mocks/state =" (clj->js @mocks/state))
  (js/console.log "REPL tip: open the shadow-cljs nREPL and run (shadow.cljs.devtools.api/repl :dev)"))

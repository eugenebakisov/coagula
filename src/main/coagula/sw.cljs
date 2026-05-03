(ns coagula.sw
  "Service worker entry point. MV3 background script.

   Responsibilities are kept thin here -- this namespace just wires Chrome
   APIs into the pure-logic namespaces (`config`, `pipeline`, `template`,
   `url-matcher`)."
  (:require [coagula.config   :as config]
            [coagula.pipeline :as pipeline]))

;; ---------------------------------------------------------------------------
;; Message dispatch
;;
;; CS -> SW protocol (per PRD §Message Protocol):
;;   {:type "keybinds" :url "..."} -> [{keybind, templateName}]
;;   {:type "activate" :template "..."} -> -- (SW initiates extraction)
;; ---------------------------------------------------------------------------

(defn ^:private on-message
  [^js msg ^js sender send-response]
  (let [type (some-> msg .-type)]
    (case type
      "keybinds"
      (let [url (.-url msg)
            kbs (config/keybinds-for-url @config/state url)]
        (send-response (clj->js kbs))
        ;; return false: synchronous response.
        false)

      "activate"
      (let [tab-id   (some-> sender .-tab .-id)
            template (.-template msg)]
        (pipeline/activate! tab-id template)
        false)

      false)))

(defn ^:dev/after-load reload!
  "Called by shadow-cljs after every hot reload."
  []
  (js/console.log "[coagula] sw reloaded"))

(defn ^:private expose-console-api!
  "Hang an ergonomic API off globalThis.coagula so it can be called from
   the service-worker devtools console:

     coagula.import(`{:pages [ ... ]}`)
     coagula.export()
     coagula.state()
     coagula.clear()

   This is the canonical way to load a grimoire.edn into the running MV3
   build until a real popup/options page exists."
  []
  ;; config/import! itself logs on success/failure, so this just adapts
  ;; the return value into a JS-friendly object.
  (set! (.-coagula js/globalThis)
        #js {:import (fn [edn-str]
                       (let [{:keys [ok error]} (config/import! edn-str)]
                         (clj->js (if ok {:ok true} {:error error}))))
             :export (fn [] (config/export))
             :state  (fn [] (clj->js @config/state))
             :clear  (fn []
                       (-> js/chrome .-storage .-local (.remove "grimoire"))
                       (reset! config/state {:pages []})
                       (js/console.log "[coagula] config cleared")
                       nil)}))

(defn init
  []
  (config/load!)
  (config/watch-storage!)
  (-> js/chrome .-runtime .-onMessage (.addListener on-message))
  (expose-console-api!)
  (js/console.log "[coagula] sw ready -- try `coagula.state()` in this console"))

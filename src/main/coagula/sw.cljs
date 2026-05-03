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

(defn init
  []
  (config/load!)
  (-> js/chrome .-runtime .-onMessage (.addListener on-message))
  (js/console.log "[coagula] sw ready"))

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
;; Two protocols share the same chrome.runtime.onMessage bus:
;;
;;   Content script -> SW (per PRD §Message Protocol):
;;     {:type "keybinds" :url "..."}        -> [{keybind, templateName}]
;;     {:type "activate" :template "..."}   -> -- (SW initiates extraction)
;;
;;   Popup -> SW:
;;     {:type "import"   :edn  "..."}       -> {ok true} | {error :read|:schema}
;;     {:type "export"}                     -> {edn "..."}
;;     {:type "validate" :edn  "..."}       -> {ok true} | {error ...}
;;     {:type "clear"}                      -> {ok true}
;;     {:type "try"      :tab-id N :url U}  -> {url U :matches [...]}
;; ---------------------------------------------------------------------------

(defn ^:private validate-result
  "Build the JS reply object for a parse result coming out of config/parse."
  [{:keys [ok error issues message]}]
  (clj->js
    (if ok
      {:ok true}
      {:error   error
       :message message
       :issues  (or issues [])})))

(defn ^:private on-message
  [^js msg ^js sender send-response]
  (js/console.log "received message: " msg)
  (let [type (some-> msg .-type)]
    (case type
      "keybinds"
      (let [url (.-url msg)
            kbs (config/keybinds-for-url @config/state url)]
        (send-response (clj->js kbs))
        false)

      "activate"
      (let [tab-id (some-> sender .-tab .-id)
            flows  (js->clj (.-flows msg))]
        (doseq [flow-name flows]
          (pipeline/activate! tab-id flow-name))
        false)

      "run-flow"
      (let [tab-id    (.-tabId msg)
            flow-name (.-flow msg)
            edn-str   (.-config msg)]
        (if edn-str
          ;; Draft config supplied by the popup -- parse and use it.
          (let [{:keys [error] cfg :ok} (config/parse edn-str)]
            (if error
              (js/console.warn "[coagula] run-flow: draft config invalid, using saved")
              (pipeline/activate! tab-id flow-name cfg)))
          ;; No draft -- fall back to persisted config.
          (pipeline/activate! tab-id flow-name))
        false)

      "import"
      (let [edn-str (.-edn msg)
            result  (config/import! edn-str)]
        (send-response (validate-result result))
        false)

      "validate"
      (let [edn-str (.-edn msg)
            result  (config/parse edn-str)]
        (send-response (validate-result result))
        false)

      "export"
      (do (send-response (config/export))
          false)

      "clear"
      (do (-> js/chrome .-storage .-local (.remove "grimoire"))
          (reset! config/state {:pages []})
          (send-response #js {:ok true})
          false)

      "try"
      (let [tab-id (.-tabId msg)
            url    (.-url msg)
            {:keys [error] config :ok} (config/parse (.-config msg))]
        (if error
          (send-response #js {:error error
                              :message "error parsing config"})
          (-> (pipeline/try-tab! tab-id url config)
              (.then (fn [data] 
                       (js/console.log data)
                       (send-response data)))
              (.catch (fn [err]
                        (send-response
                         #js {:error "internal"
                              :message (str (or (some-> ^js err .-message) err))})))))
        ;; return true: response will be sent asynchronously.
        true)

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

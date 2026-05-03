(ns coagula.config
  "Config Manager (per PRD §Modules.3).

   Reads/writes `grimoire.edn` to/from chrome.storage.local, parses EDN,
   exposes keybind lookup keyed by URL. Cached in an atom; reloaded on
   import."
  (:require [cljs.reader :as edn]
            [coagula.url-matcher :as url-matcher]))

(defonce state
  (atom {:pages []}))

(def ^:private storage-key "grimoire")

;; ---------------------------------------------------------------------------
;; Persistence
;; ---------------------------------------------------------------------------

(defn ^:private read-storage
  "Returns a Promise resolving to the raw EDN string (or nil)."
  []
  (-> (.-local (.-storage js/chrome))
      (.get #js [storage-key])
      (.then (fn [obj]
               (some-> obj (aget storage-key))))))

(defn ^:private write-storage
  [^String edn-str]
  (-> (.-local (.-storage js/chrome))
      (.set (doto (js-obj) (aset storage-key edn-str)))))

;; ---------------------------------------------------------------------------
;; EDN parsing / serialisation
;; ---------------------------------------------------------------------------

(defn parse
  "Parse an EDN string into a config map.
   Returns {:ok config} or {:error msg}."
  [edn-str]
  (try
    (let [parsed (edn/read-string edn-str)]
      (if (and (map? parsed) (vector? (:pages parsed)))
        {:ok parsed}
        {:error "config must be a map with :pages vector"}))
    (catch :default e
      {:error (str "EDN parse error: " (.-message e))})))

(defn serialize
  "Pretty-print a config map back to EDN."
  [config]
  (pr-str config))

;; ---------------------------------------------------------------------------
;; Public API
;; ---------------------------------------------------------------------------

(defn load!
  "Read the persisted config into the cache atom."
  []
  (-> (read-storage)
      (.then (fn [edn-str]
               (when edn-str
                 (let [{:keys [ok error]} (parse edn-str)]
                   (cond
                     ok    (reset! state ok)
                     error (js/console.warn "[coagula] config load error:" error))))))))

(defn import!
  "Validate `edn-str`, persist, and update cache.
   Returns {:ok config} or {:error msg}.

   Always logs on failure -- callers may discard the return value but a
   rejected import must never be silent."
  [edn-str]
  (let [{:keys [ok error] :as result} (parse edn-str)]
    (cond
      ok    (do (write-storage edn-str)
                (reset! state ok))
      error (js/console.warn "[coagula] import rejected:" error))
    result))

(defn ^:private on-storage-change
  "Refresh the cached config when storage.local.grimoire changes from any
   source (devtools paste, future popup, chrome sync, ...).

   Logs and keeps the previous cached config on parse failure -- a bad
   write from another source must not silently leave the SW running with
   no config."
  [^js changes ^js area]
  (when (and (= area "local")
             (some? (aget changes storage-key)))
    (let [new-val (some-> changes (aget storage-key) .-newValue)]
      (cond
        (nil? new-val)
        (js/console.info "[coagula] grimoire cleared from storage")

        :else
        (let [{:keys [ok error]} (parse new-val)]
          (cond
            ok    (do (reset! state ok)
                      (js/console.log "[coagula] grimoire reloaded from storage"))
            error (js/console.warn
                    "[coagula] storage update rejected, keeping previous config:"
                    error)))))))

(defn watch-storage!
  "Install the storage.onChanged listener. Idempotent-ish -- safe to call
   from sw/init since chrome dedupes by reference and we always pass the
   same fn."
  []
  (-> js/chrome .-storage .-onChanged (.addListener on-storage-change)))

(defn export
  "Serialize the current cached config."
  []
  (serialize @state))

(defn page-for-url
  "Return the first page-config whose :pattern matches `url`, or nil."
  [config url]
  (->> (:pages config)
       (some (fn [page]
               (when (url-matcher/match? (:pattern page) url)
                 page)))))

(defn keybinds-for-url
  "List of {:keybind ... :templateName ...} for the page matching `url`."
  [config url]
  (when-let [page (page-for-url config url)]
    (mapv (fn [t] {:keybind     (:keybind t)
                   :templateName (name (:name t))})
          (:templates page))))

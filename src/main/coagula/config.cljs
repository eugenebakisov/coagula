(ns coagula.config
  "Config Manager (per PRD §Modules.3)."
  (:require [cljs.reader        :as edn]
            [coagula.schema     :as schema]
            [coagula.url-matcher :as url-matcher]))

(defonce state
  (atom {:pages []}))

(def ^:private storage-key "grimoire")

(defn ^:private read-storage
  []
  (-> (.-local (.-storage js/chrome))
      (.get #js [storage-key])
      (.then (fn [obj]
               (some-> obj (aget storage-key))))))

(defn ^:private write-storage
  [^String edn-str]
  (-> (.-local (.-storage js/chrome))
      (.set (doto (js-obj) (aset storage-key edn-str)))))

(defn parse
  [edn-str]
  (let [parsed-or-err
        (try
          [::ok (edn/read-string edn-str)]
          (catch :default e
            [::read-error (.-message e)]))]
    (cond
      (= ::read-error (first parsed-or-err))
      {:error   :read
       :message (str "EDN parse error: " (second parsed-or-err))}

      :else
      (let [parsed (second parsed-or-err)]
        (if (schema/valid? parsed)
          {:ok parsed}
          {:error   :schema
           :issues  (schema/humanize parsed)
           :message (or (schema/humanize-as-string parsed)
                        "config does not match schema")})))))

(defn serialize
  [config]
  (pr-str config))

(defn load!
  []
  (-> (read-storage)
      (.then (fn [edn-str]
               (when edn-str
                 (let [{:keys [ok message]} (parse edn-str)]
                   (cond
                     ok      (reset! state ok)
                     message (js/console.warn
                               "[coagula] config load rejected:\n"
                               message))))))))

(defn import!
  [edn-str]
  (let [{:keys [ok message] :as result} (parse edn-str)]
    (cond
      ok      (do (write-storage edn-str)
                  (reset! state ok))
      message (js/console.warn "[coagula] import rejected:\n" message))
    result))

(defn ^:private on-storage-change
  [^js changes ^js area]
  (when (and (= area "local")
             (some? (aget changes storage-key)))
    (let [new-val (some-> changes (aget storage-key) .-newValue)]
      (cond
        (nil? new-val)
        (js/console.info "[coagula] grimoire cleared from storage")

        :else
        (let [{:keys [ok message]} (parse new-val)]
          (cond
            ok      (do (reset! state ok)
                        (js/console.log "[coagula] grimoire reloaded from storage"))
            message (js/console.warn
                      "[coagula] storage update rejected, keeping previous config:\n"
                      message)))))))

(defn watch-storage!
  []
  (-> js/chrome .-storage .-onChanged (.addListener on-storage-change)))

(defn export
  []
  (serialize @state))

(defn page-for-url
  [config url]
  (->> (:pages config)
       (some (fn [page]
               (when (url-matcher/match? (:url page) url)
                 page)))))

(defn pages-for-url
  [config url]
  (->> (:pages config)
       (filterv (fn [page]
                  (url-matcher/match? (:url page) url)))))

(defn keybinds-for-url
  "List of {:keybind ... :flowName ...} for the pages matching `url`."
  [config url]
  (let [pages (pages-for-url config url)]
    (mapv (fn [f] {:keybind (-> f :trigger :keybind)
                   :flowName (name (:name f))})
          (mapcat :flows pages))))
(ns coagula.popup.sw-io
  "Promise-returning wrappers around chrome.runtime.sendMessage so the
   popup can talk to its own service worker. All replies are converted
   from JS objects to keyword-key CLJS maps at the boundary so the rest
   of the popup is plain CLJS data.")

(defn ^:private send!
  "Wraps chrome.runtime.sendMessage in a Promise."
  [msg]
  (js/Promise.
    (fn [resolve reject]
      (try
        (-> (.-runtime js/chrome)
            (.sendMessage (clj->js msg)
                          (fn [resp]
                            (let [err (some-> js/chrome .-runtime .-lastError)]
                              (if err
                                (reject (or (.-message err) "runtime error"))
                                (resolve (js->clj resp :keywordize-keys true)))))))
        (catch :default e (reject e))))))

(defn export!   []    (send! {:type "export"}))
(defn import!   [edn] (send! {:type "import"   :edn edn}))

(defn try!
  "Run Try-it for the active tab. Caller supplies tab-id and url; the
   popup gets these from chrome.tabs.query."
  [tab-id url config]
  (send! {:type "try" :tabId tab-id :url url :config config}))

(defn run-flow!
  "Trigger a flow for a specific tab. When `config` (an EDN string) is
   supplied, the SW uses it instead of the persisted grimoire -- this
   lets the popup run the draft the user is currently editing."
  [tab-id flow-name config]
  (send! (cond-> {:type "run-flow" :tabId tab-id :flow (name flow-name)}
           config (assoc :config config))))

(defn active-tab!
  "Promise resolving to {:id N :url \"...\"} for the active tab in the
   current window, or nil if none accessible."
  []
  (js/Promise.
    (fn [resolve _reject]
      (-> (.-tabs js/chrome)
          (.query #js {:active true :currentWindow true}
                  (fn [tabs]
                    (let [^js tab (some-> tabs (aget 0))]
                      (resolve (when tab
                                 {:id  (.-id tab)
                                  :url (.-url tab)})))))))))

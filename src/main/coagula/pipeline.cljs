(ns coagula.pipeline
  "Pipeline Orchestrator (per PRD §Modules.2).

   activate! drives the extract -> validate -> render -> output flow.
   The orchestrator is parameterised by an effects map so it can be tested
   without real chrome.* APIs."
  (:require [clojure.string   :as str]
            [coagula.config   :as config]
            [coagula.template :as template]))

;; ---------------------------------------------------------------------------
;; Effects abstraction.
;;
;; In production the SW supplies real chrome.tabs.sendMessage. In tests we
;; pass stubs.
;; ---------------------------------------------------------------------------

(defn ^:private send-to-tab!
  [tab-id msg cb]
  (-> js/chrome .-tabs (.sendMessage tab-id (clj->js msg) cb)))

(defn ^:private projection->wire
  "Normalize the user's :take into the canonical [tag, name?] tuple the
   content script consumes.

     :text                -> [\"text\"]
     :html                -> [\"html\"]
     [:attr \"href\"]     -> [\"attr\" \"href\"]
     [:prop \"href\"]     -> [\"prop\" \"href\"]
     nil                  -> [\"text\"]"
  [proj]
  (cond
    (nil? proj)        ["text"]
    (keyword? proj)    [(name proj)]
    (sequential? proj) [(name (first proj)) (second proj)]
    :else              ["text"]))

(defn extraction-descriptors
  "Compile the page's :extractions map into the descriptor list sent to
   the content script. Public so tests can pin the wire shape without
   mocking chrome.*"
  [extractions]
  (mapv (fn [[k spec]]
          (cond-> {:name (name k)}
            (:selector spec) (assoc :type  "selector"
                                    :val   (:selector spec)
                                    :multi (boolean (:multi spec))
                                    :take  (projection->wire (:take spec)))
            (:source spec)   (assoc :type (name (:source spec)))))
        extractions))

(defn ^:private results->extractions
  "Re-key the {string -> value} map returned by the content script into
   the {keyword -> value} shape templates consume, scoped to the page's
   declared extractions."
  [page results]
  (into {}
        (for [[k _] (:extractions page)]
          [k (get results (name k))])))

(defn handle-results
  "Pure: take extracted values + a page+template config and produce the
   side-effect descriptors that should be sent to the content script."
  [page template-cfg results]
  (let [extractions       (results->extractions page results)
        {:keys [ok error]} (template/render (:body template-cfg) extractions)]
    (if ok
      [{:type :clipboard :text ok}
       {:type :toast     :text "Copied" :variant :success}]
      [{:type :toast
        :text (str "Missing: "
                   (str/join ", " (map name (:missing error))))
        :variant :error}])))

;; ---------------------------------------------------------------------------
;; Try-it (popup driver)
;;
;; Same render path as activate!, but instead of producing clipboard +
;; toast effects it returns a data structure for the popup to display.
;; Cross-page shadowing on keybinds is computed here so the popup can
;; show "this template will not fire because an earlier page already
;; binds the keybind".
;; ---------------------------------------------------------------------------

(defn try-pages-data
  "Pure: given a vector of matching pages (declared order) and a vector
   of result-maps aligned to those pages, return the structure consumed
   by the popup's Try-it pane.

   Shape:
     [{:pattern  \"...\"
       :templates
       [{:name     :review-request
         :keybind  \"ctrl+shift+1\"
         :shadowed false           ;; true if an earlier page bound this keybind
         :ok       \"rendered\"}    ;; or
         :error    {:missing #{...}}}}]"
  [pages results-per-page]
  (let [seen-keybinds (atom #{})]
    (->> pages
         (map-indexed
           (fn [idx page]
             (let [results     (nth results-per-page idx {})
                   extractions (results->extractions page results)]
               {:pattern (:pattern page)
                :templates
                (mapv
                  (fn [t]
                    (let [kb        (:keybind t)
                          shadowed? (contains? @seen-keybinds kb)
                          rendered  (template/render (:body t) extractions)]
                      (swap! seen-keybinds conj kb)
                      (merge {:name     (:name t)
                              :keybind  kb
                              :shadowed shadowed?}
                             rendered)))
                  (:templates page))})))
         vec)))

(defn ^:private extract-from-tab!
  "Send one extract message per page in parallel; resolve to a JS array
   of `results` objects aligned with `pages`."
  [tab-id pages]
  (js/Promise.all
    (into-array
      (map (fn [page]
             (js/Promise.
               (fn [resolve _reject]
                 (send-to-tab!
                   tab-id
                   {:type      :extract
                    :selectors (extraction-descriptors (:extractions page))}
                   (fn [resp]
                     (resolve (or (some-> ^js resp .-results) #js {})))))))
           pages))))

(defn try-tab!
  "Promise-returning entry point used by the SW's `try` message handler.
   `tab-id` and `url` are supplied by the popup (which got them from
   chrome.tabs.query)."
  [tab-id url config]
  (let [pages (config/pages-for-url config url)]
    (if (empty? pages)
      (js/Promise.resolve (clj->js {:url url :matches []}))
      (-> (extract-from-tab! tab-id pages)
          (.then (fn [^js results-array]
                   (let [results (mapv #(js->clj % :keywordize-keys false)
                                       (array-seq results-array))
                         data    (try-pages-data pages results)]
                     (clj->js {:url url :matches data}))))))))

;; ---------------------------------------------------------------------------
;; Side-effecting entry point used by the SW
;; ---------------------------------------------------------------------------

(defn activate!
  [tab-id template-name]
  (-> js/chrome .-tabs
      (.get tab-id
            (fn [tab]
              (let [url      (some-> tab .-url)
                    config   @config/state
                    page     (config/page-for-url config url)
                    template (some #(when (= (name (:name %)) template-name) %)
                                   (:templates page))]
                (when (and page template)
                  (send-to-tab!
                    tab-id
                    {:type :extract
                     :selectors (extraction-descriptors (:extractions page))}
                    (fn [resp]
                      (let [results (some-> resp (.-results) (js->clj :keywordize-keys false))]
                        (doseq [msg (handle-results page template results)]
                          (send-to-tab! tab-id msg (fn [])))))))))))) 

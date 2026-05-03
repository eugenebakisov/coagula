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

(defn handle-results
  "Pure: take extracted values + a page+template config and produce the
   side-effect descriptors that should be sent to the content script."
  [page template-cfg results]
  (let [extractions (into {}
                          (for [[k _] (:extractions page)]
                            [k (get results (name k))]))
        {:keys [ok error]} (template/render (:body template-cfg) extractions)]
    (if ok
      [{:type :clipboard :text ok}
       {:type :toast     :text "Copied" :variant :success}]
      [{:type :toast
        :text (str "Missing: "
                   (str/join ", " (map name (:missing error))))
        :variant :error}])))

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

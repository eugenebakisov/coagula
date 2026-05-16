(ns coagula.popup
  (:require
   [replicant.dom :as r]
   [coagula.popup.sw-io :as sw]
   [coagula.popup.state :as st]
   [coagula.schema :as schema]
   [clojure.string :as str]
   [cljs.reader :as edn]
   [cljs.pprint :as pp]))

(defonce popup-state (atom st/initial))

;; ---------------------------------------------------------------------------
;; Helpers
;; ---------------------------------------------------------------------------

(defn- try-read-edn-string [edn-str]
  (try
    (edn/read-string edn-str)
    (catch js/Error _ nil)))

(defn- pprint-edn [edn-str]
  (->> edn-str
       try-read-edn-string
       pp/pprint
       with-out-str))

;; ---------------------------------------------------------------------------
;; Event handlers
;; ---------------------------------------------------------------------------

(defonce preview-timer (atom nil))

(defn- schedule-preview []
  (when-let [t @preview-timer]
    (js/clearTimeout t))
  (reset! preview-timer
          (js/setTimeout
           (fn []
             (let [{:keys [config auto-preview?]} @popup-state]
               (when auto-preview?
                 ;; Instead of calling on-preview directly, we declare it above
                 ;; or just implement the body here to avoid forward-declaration issues
                 (let [{:keys [tab config]} @popup-state]
                   (when (and tab (:id tab))
                     (swap! popup-state st/preview-pending)
                     (-> (sw/try! (:id tab) (:url tab) config)
                         (.then  #(if (:error %)
                                    (swap! popup-state st/preview-error (:message %))
                                    (swap! popup-state st/preview-ok %)))
                         (.catch #(swap! popup-state st/preview-error (str %)))))))))
           500)))

(defn- on-preview []
  (let [{:keys [tab config]} @popup-state]
    (when (and tab (:id tab))
      (swap! popup-state st/preview-pending)
      (-> (sw/try! (:id tab) (:url tab) config)
          (.then  #(if (:error %)
                     (swap! popup-state st/preview-error (:message %))
                     (swap! popup-state st/preview-ok %)))
          (.catch #(swap! popup-state st/preview-error (str %)))))))

(defn- on-input [e]
  (let [v (.. e -target -value)]
    (js/localStorage.setItem "coagula_draft" v)
    (swap! popup-state st/set-config v)
    (when (:auto-preview? @popup-state)
      (schedule-preview))))

(defn- on-toggle-auto []
  (swap! popup-state st/toggle-auto-preview)
  (let [auto? (:auto-preview? @popup-state)]
    (js/localStorage.setItem "coagula_auto_preview" (str auto?))
    (when auto?
      (schedule-preview))))

(defn- on-apply []
  (-> (sw/import! (:config @popup-state))
      (.then #(do
                (js/localStorage.removeItem "coagula_draft")
                (swap! popup-state st/set-applied (:config @popup-state))))))

(defn- on-export []
  (-> (sw/export!)
      (.then #(let [pretty (pprint-edn %)]
                (js/localStorage.removeItem "coagula_draft")
                (swap! popup-state st/set-applied pretty)
                (swap! popup-state st/set-config  pretty)))))

(defn- on-run-flow [tab-id flow-name]
  (sw/run-flow! tab-id flow-name (:config @popup-state)))

(defn- on-add-page-scaffold []
  (let [{:keys [tab config]} @popup-state
        url        (:url tab)
        base       (if (str/blank? config)
                     {:pages []}
                     (or (try-read-edn-string config) {:pages []}))]
    (when url
      (let [new-page   {:url url
                        :inputs     {:url {:url :current}}
                        :transforms {:res {:template "URL: {{url}}"}}
                        :flows      [{:name    :copy-url
                                      :trigger {:manual true}
                                      :outputs [{:clipboard :res}]}]}
            new-config (pprint-edn (pr-str (update base :pages (fnil conj []) new-page)))]
        (js/localStorage.setItem "coagula_draft" new-config)
        (swap! popup-state st/set-config new-config)))))

;; ---------------------------------------------------------------------------
;; Sub-views
;; ---------------------------------------------------------------------------

(defn- render-validation-status [msg]
  (when msg
    [:div.status.err msg]))

(defn- render-flow-preview [flow tab]
  [:div.template
   [:div.template-head
    [:span.name (name (:name flow))]
    (when-let [kb (:keybind flow)]
      [:span.keybind (str "→ " kb)])
    (when (:shadowed flow)
      [:span.badge.shadowed "shadowed"])
    [:button.run-btn
     {:on {:click #(on-run-flow (:id tab) (:name flow))}}
     "▶ Run"]]
   (for [out (:outputs flow)]
     (if (= "error" (:variant out))
       [:div.body.error (str (:type out) ": " (:text out))]
       [:pre.body (str/join ""
                            [(name (:type out)) ": "
                             (or (:text out) "")
                             (when (:css out) (str " → " (:css out)))])]))])

(defn- render-preview [{:keys [preview tab]}]
  (case (:status preview)
    :idle    nil
    :pending [:div.status.muted "computing preview…"]
    :error   [:div.status.err (or (:message preview) "preview failed")]
    :ok      (let [matches (:matches preview)]
               (if (empty? matches)
                 [:div.status.muted "no matching flows for this URL"]
                 [:div.preview
                  (for [{:keys [url flows]} matches]
                    [:div.match
                     [:div.match-pattern url]
                     (for [flow flows]
                       (render-flow-preview flow tab))])]))))

;; ---------------------------------------------------------------------------
;; Root view
;; ---------------------------------------------------------------------------

(defn view [{:keys [tab config] :as s}]
  (let [parsed (try-read-edn-string config)
        valid? (schema/valid? parsed)]
    [:div
     [:header
      [:h1 [:span.sigil "✦"] "Solve et Coagula " [:span.sigil "✦"]]
      (when-let [url (:url tab)]
        [:div.url-bar url])]
     [:textarea {:value config :on {:input on-input}}]
     [:div.row
      [:label.toggle
       [:input {:type "checkbox"
                :checked (:auto-preview? s)
                :on {:change on-toggle-auto}}]
       "Auto-preview"]
      [:button {:on {:click on-preview}} "Preview"]
      [:button {:on {:click on-add-page-scaffold}
                :title "Add a scaffold flow for the current page URL"}
       "+ Page"]
      [:button {:on {:click on-export} :disabled (not (st/dirty? s))}
       "Discard"]
      [:button.primary {:on {:click on-apply}
                        :disabled (not (and valid? (st/dirty? s)))}
       "Save"]]

     (render-validation-status
      (or (when (nil? parsed) "config is not valid EDN")
          (schema/humanize-as-string parsed)))

     (render-preview s)]))

;; ---------------------------------------------------------------------------
;; Mount
;; ---------------------------------------------------------------------------

(defn ^:dev/after-load reload! []
  (r/render (js/document.getElementById "app") (view @popup-state)))

(defn ^:export init []
  (let [el (js/document.getElementById "app")]
    (add-watch popup-state ::render
               (fn [_ _ _ s] (r/render el (view s)))))
  
  (when (= "true" (js/localStorage.getItem "coagula_auto_preview"))
    (swap! popup-state assoc :auto-preview? true))

  (-> (sw/active-tab!)
      (.then #(swap! popup-state st/set-tab %)))
  
  (-> (sw/export!)
      (.then #(let [pretty (pprint-edn %)]
                (swap! popup-state st/set-applied pretty)
                (if-let [draft (js/localStorage.getItem "coagula_draft")]
                  (swap! popup-state st/set-config draft)
                  (swap! popup-state st/set-config pretty))))))

(comment
  (swap! popup-state st/set-config
         (pprint-edn
          (pr-str {:pages [{:url "https://example.com/*"
                            :inputs {:title {:css "h1"}}
                            :flows [{:name :copy
                                     :trigger {:keybind "ctrl+shift+1"}
                                     :transforms {:res {:template "{{title}}"}}
                                     :outputs [{:clipboard :res}]}]}]}))))

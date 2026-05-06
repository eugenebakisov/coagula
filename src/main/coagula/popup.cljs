(ns coagula.popup
  (:require
   [replicant.dom :as r]
   [coagula.popup.sw-io :as sw]
   [coagula.popup.state :as st]
   [coagula.schema :as schema]
   [cljs.reader :as edn]
   [cljs.pprint :as pp]))

(defonce popup-state (atom st/initial) )

(defn- render-validation-status [validation-failure]
  (when validation-failure
    [:div.status.err
     validation-failure
     #_(when-let [issues (seq (:issues validation-failure))]
       [:ul
        (for [{:keys [path message]} issues]
          [:li (str path ": " message)])])]))

(defn- render-preview-status [{:keys [preview _tab]}]
  (case (:status preview)
    :idle    nil
    :pending [:div.status.muted "computing preview…"]
    :error   [:div.status.err (or (:message preview) "preview failed")]
    :ok      (let [matches (:matches preview)]
               (if (empty? matches)
                 [:div.status.muted "no matches for this URL"]
                 [:div.preview
                  (for [{:keys [url flows]} matches]
                    [:div.match
                     [:div.match-pattern url]
                     (for [flow flows]
                       [:div.template
                        [:div.template-head
                         [:span.name (:name flow)]
                         [:span.keybind (str "→ " (:keybind flow))]
                         (when (:shadowed flow)
                           [:span.badge.shadowed "shadowed"])]
                        (for [out (:outputs flow)]
                          (if (= "error" (:variant out))
                            [:div.body.error (str (:type out) ": " (:text out))]
                            [:pre.body (str (:type out) ": " (:text out)
                                            (when (:css out) (str " -> " (:css out))))]))])]) ]))))

(defn- on-input [e]
  (let [v (.. e -target -value)]
    (swap! popup-state st/set-config v)))

(defn- on-try-it []
  (let [{:keys [tab config]} @popup-state]
    (when (and tab (:id tab))
      (swap! popup-state st/preview-pending)
      (-> (sw/try! (:id tab) (:url tab) config)
          (.then #(swap! popup-state st/preview-ok %))
          (.catch #(swap! popup-state st/preview-error (str %)))))))

(defn- on-apply []
  (let [{:keys [config]} @popup-state]
    (-> (sw/import! config)
        (.then #(swap! popup-state st/set-applied config)))))

(defn- try-read-edn-string [edn-str]
  (try
    (edn/read-string edn-str)
    (catch js/Error _
      nil)))

(defn- pprint-edn [edn-str]
  (->> edn-str
       try-read-edn-string
       pp/pprint
       with-out-str))

(defn- on-export []
  (-> (sw/export!)
      (.then #(do
                (swap! popup-state st/set-applied (pprint-edn %))
                (swap! popup-state st/set-config  (pprint-edn %))))))

(defn- on-toggle-auto []
  (swap! popup-state st/toggle-auto-preview))

(defn view [{:keys [tab config] :as s}]
  (let [parsed-config (try-read-edn-string config)
        valid? (schema/valid? parsed-config)]
    [:div
     [:header
      [:h1
       [:span.sigil "✦"]
       "Solve et Coagula "
       [:span.sigil "✦"]]
      (when-let [url (:url tab)]
        [:span.url url])]
     [:textarea
      {:value config
       :on {:input on-input}}]
     [:div.row
      [:label.toggle
       [:input
        {:type "checkbox"
         :checked (:auto-preview? s)
         :on {:change on-toggle-auto}}]
       "Auto-preview"]
      [:button {:on {:click on-try-it}}
       "Run"]
      [:button {:on {:click on-export} :disabled (not (st/dirty? s))}
       "Discard changes"]
      [:button.primary {:on {:click on-apply} :disabled (not (and valid? (st/dirty? s)))}
       "Save"]]

     (render-validation-status (or (when (nil? parsed-config)
                                     "config is not a valid EDN")
                                   (schema/humanize-as-string parsed-config)
                                   ))
     (render-preview-status s)]))

(defn ^:dev/after-load reload! []
  (->> popup-state
       deref
       view
       (r/render (js/document.getElementById "app"))))

(defn ^:export init []
  (let [el (js/document.getElementById "app")]
    (add-watch
     popup-state
     identity
     (fn [_ _ _ newState]
       (->> newState
            view
            (r/render el))))) 

  (-> (sw/active-tab!)
      (.then #(swap! popup-state st/set-tab %)))
  (on-export))

(comment
  (init) 
  (with-out-str (pp/pprint (edn/read-string (:config @popup-state))))

  #_(schema/explain-data (:config @popup-state) )

  (swap! popup-state st/set-config
         (pr-str
          {:pages
           [{:url "https://a.yandex-team.ru/review/*/details"
             :inputs {:title {:css "h2"}}
             :flows [{:name :pr-title
                      :trigger {:keybind "ctrl+shift+1"}
                      :transforms {:res {:template "PR: [{{title}}]\n\nOkie?"}}
                      :outputs [{:clipboard :res}]}]}]}))

  (try-read-edn-string (str "}" (:config @popup-state)) )

  (try-read-edn-string
   (pr-str
    {:pages
     [{:url "https://example.com"
       :flows [{:name :test
                :trigger {:keybind "ctrl+1"}
                :outputs [{:toast :test}]}]}]}))

  ;
  )
;; => nil

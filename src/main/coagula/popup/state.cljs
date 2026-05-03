(ns coagula.popup.state
  "Pure state model + reducers for the popup. The shell in coagula.popup
   wires these to chrome.runtime. Anything that touches chrome.* lives
   in coagula.popup.sw-io.

   State shape:
     {:tab        {:id N :url \"...\"} | nil
      :applied    \"<edn from storage>\"
      :draft      \"<editor contents>\"
      :validation {:status :ok | :error | :pending
                   :message \"...\"
                   :issues  [{:path :message}]}
      :preview    {:status :idle | :pending | :ok | :error
                   :matches [...]
                   :message \"...\"}
      :auto-preview? boolean}")

(def initial
  {:tab           nil
   :applied       ""
   :draft         ""
   :validation    {:status :pending}
   :preview       {:status :idle :matches []}
   :auto-preview? false})

(defn dirty?
  [{:keys [draft applied]}]
  (not= draft applied))

(defn applyable?
  [{:keys [validation] :as state}]
  (and (= :ok (:status validation))
       (dirty? state)))

(defn set-tab     [s tab]     (assoc s :tab tab))
(defn set-applied [s edn-str] (assoc s :applied edn-str))
(defn set-draft   [s edn-str] (assoc s :draft   edn-str))

(defn rollback
  [s]
  (assoc s :draft (:applied s)))

(defn merge-validation
  "Translate an SW reply for `import|validate` into the popup's
   validation slot."
  [s reply]
  (assoc s :validation
         (cond
           (:ok reply)
           {:status :ok}

           (:error reply)
           {:status  :error
            :message (or (:message reply) "invalid")
            :issues  (or (:issues reply) [])}

           :else
           {:status :pending})))

(defn preview-pending [s] (assoc s :preview {:status :pending :matches []}))
(defn preview-error
  [s message]
  (assoc s :preview {:status :error :matches [] :message message}))
(defn preview-ok
  [s data]
  (assoc s :preview {:status  :ok
                     :url     (:url data)
                     :matches (or (:matches data) [])}))

(defn toggle-auto-preview
  [s]
  (update s :auto-preview? not))

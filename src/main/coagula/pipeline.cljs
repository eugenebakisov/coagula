(ns coagula.pipeline
  "Pipeline Orchestrator for the Data Flows architecture."
  (:require [clojure.string   :as str]
            [coagula.config   :as config]
            [coagula.template :as template]
            [clojure.set      :as set]))

;; ---------------------------------------------------------------------------
;; Normalization
;; ---------------------------------------------------------------------------

(defn ^:private normalize-spec
  "Converts a key-as-type spec (e.g. {:css \".title\"}) to an explicit
   :type spec (e.g. {:type :css, :css \".title\"})"
  [spec known-types]
  (let [type-key (some known-types (keys spec))]
    (assoc spec :type type-key)))

(def ^:private input-types #{:css :url :modal :clipboard :static})
(def ^:private transform-types #{:regex :lookup :dedupe :join :replace :split :template})
(def ^:private output-types #{:clipboard :toast :fill})

(defn normalize-input [spec] (normalize-spec spec input-types))
(defn normalize-transform [spec] (normalize-spec spec transform-types))
(defn normalize-output [spec] (normalize-spec spec output-types))

;; ---------------------------------------------------------------------------
;; Effects abstraction
;; ---------------------------------------------------------------------------

(defn ^:private send-to-tab!
  [tab-id msg cb]
  (-> js/chrome .-tabs (.sendMessage tab-id (clj->js msg) cb)))

(defn ^:private projection->wire
  [proj]
  (cond
    (nil? proj)        ["text"]
    (keyword? proj)    [(name proj)]
    (sequential? proj) [(name (first proj)) (second proj)]
    :else              ["text"]))

(defn compile-inputs
  "Compile the merged inputs map into descriptor list for the content script."
  [inputs]
  (mapv (fn [[k spec]]
          (let [norm (normalize-input spec)]
            (cond-> {:name (name k) :type (name (:type norm))}
              (= :css (:type norm)) (assoc :val (:css norm)
                                           :multi (boolean (:multi norm))
                                           :take (projection->wire (:take norm)))
              (= :modal (:type norm)) (assoc :val (:modal norm)
                                             :default (:default norm)
                                             :description (:description norm))
              (= :static (:type norm)) (assoc :val (:static norm)))))
        inputs))

(defn ^:private merge-flow-config
  [page flow]
  {:inputs (merge (:inputs page) (:inputs flow))
   :transforms (merge (:transforms page) (:transforms flow))
   :outputs (:outputs flow)})

;; ---------------------------------------------------------------------------
;; Topological Sort
;; ---------------------------------------------------------------------------

(defn ^:private transform-deps
  [norm-spec]
  (case (:type norm-spec)
    :regex    #{(:regex norm-spec)}
    :lookup   #{(:lookup norm-spec)}
    :dedupe   #{(:dedupe norm-spec)}
    :join     #{(:join norm-spec)}
    :replace  #{(:replace norm-spec)}
    :split    #{(:split norm-spec)}
    :template (let [{:keys [required optional]} (template/classify-vars (:template norm-spec))]
                (set/union required optional))
    #{}))

(defn toposort
  "Kahn's algorithm. Takes a map of {node -> #{dependencies}}.
   Returns [sorted-nodes] or {:error :cycle}."
  [deps-map]
  (let [nodes (set (keys deps-map))
        ;; Only consider dependencies that are other transforms (nodes in the graph)
        graph (into {} (map (fn [n] [n (set/intersection nodes (get deps-map n #{}))]) nodes))]
    (loop [g graph
           sorted []]
      (if (empty? g)
        sorted
        (let [no-deps (->> g
                           (filter (fn [[_ deps]] (empty? deps)))
                           (map first)
                           set)]
          (if (empty? no-deps)
            {:error :cycle}
            (let [next-g (->> g
                              (remove (fn [[n _]] (contains? no-deps n)))
                              (map (fn [[n deps]] [n (set/difference deps no-deps)]))
                              (into {}))]
              (recur next-g (into sorted no-deps)))))))))

;; ---------------------------------------------------------------------------
;; Evaluation
;; ---------------------------------------------------------------------------

(defn ^:private auto-map
  "Applies f to val. If val is a collection, maps f over it."
  [val f]
  (if (sequential? val)
    (mapv f val)
    (f val)))

(defn ^:private eval-transform
  [norm-spec context]
  (case (:type norm-spec)
    :regex
    (let [input-val (get context (:regex norm-spec))
          re (re-pattern (:pattern norm-spec))]
      (if (sequential? input-val)
        ;; auto-map for array: produce array of full matches, flatten groups into arrays
        (let [matches (keep #(re-matches re %) input-val)]
          (if (empty? matches)
            {:match [] :groups {}}
            ;; Note: re-matches returns strings for match/groups.
            ;; We'd need named groups parsing which JS regex supports via (.exec re str) -> .groups
            ;; ClojureScript's re-matches doesn't return named groups natively as a map in all environments,
            ;; but let's assume we use JS regex exec for named groups.
            (let [js-re (js/RegExp. (:pattern norm-spec))
                  execs (keep #(some-> (.exec js-re %) (js->clj :keywordize-keys true)) input-val)]
              {:match (mapv first execs)
               ;; This is a simplification for MVP. We will extract JS groups properly.
               :groups {}})))
        
        ;; Scalar regex
        (let [js-re (js/RegExp. (:pattern norm-spec))
              exec  (.exec js-re input-val)]
          (if exec
            (let [groups (some-> exec .-groups (js->clj :keywordize-keys true))]
              {:match (aget exec 0)
               :groups (or groups {})})
            {:match nil :groups {}}))))

    :lookup
    (let [input-val (get context (:lookup norm-spec))
          mapping   (:map norm-spec)
          default   (:default norm-spec)]
      {:match (auto-map input-val #(get mapping % default))})

    :dedupe
    (let [input-val (get context (:dedupe norm-spec))]
      {:match (if (sequential? input-val) (vec (distinct input-val)) input-val)})

    :join
    (let [input-val (get context (:join norm-spec))
          sep (:separator norm-spec)
          prefix (or (:prefix norm-spec) "")]
      {:match (if (sequential? input-val)
                (str/join sep (map #(str prefix %) input-val))
                (str prefix input-val))})

    :replace
    (let [input-val (get context (:replace norm-spec))
          js-re (js/RegExp. (:pattern norm-spec) "g")
          rep-fn #(some-> % str (.replace js-re (:with norm-spec)))]
      {:match (auto-map input-val rep-fn)})

    :split
    (let [input-val (get context (:split norm-spec))
          js-re (js/RegExp. (:separator norm-spec))
          split-fn #(some-> % str (.split js-re) js->clj vec)]
      {:match (auto-map input-val split-fn)})

    :template
    (let [res (template/render (:template norm-spec) context)]
      (if (:ok res)
        {:match (:ok res)}
        {:error (:error res)}))))

(defn ^:private results->context
  [inputs results]
  (into {}
        (for [[k _] inputs]
          [k (get results (name k))])))

(defn eval-flow
  "Evaluates a flow given extracted results. Returns output messages."
  [page flow results]
  (let [cfg (merge-flow-config page flow)
        inputs (:inputs cfg)
        context (results->context inputs results)
        transforms (:transforms cfg)
        
        deps-map (into {} (map (fn [[k spec]] [k (transform-deps (normalize-transform spec))]) transforms))
        sorted-keys (toposort deps-map)]
    
    (if (:error sorted-keys)
      [{:type :toast :text "Cycle in transforms" :variant :error}]
      (loop [keys-to-eval sorted-keys
             ctx context]
        (if (empty? keys-to-eval)
          ;; All transforms evaluated. Generate outputs.
          (mapv (fn [out-spec]
                  (let [norm (normalize-output out-spec)]
                    (case (:type norm)
                      :clipboard {:type :clipboard :text (get ctx (:clipboard norm))}
                      :toast {:type :toast :text (get ctx (:toast norm)) :variant :success}
                      :fill {:type :fill :css (:css norm) :text (get ctx (:fill norm))})))
                (:outputs cfg))
          
          (let [k (first keys-to-eval)
                spec (normalize-transform (get transforms k))
                res (eval-transform spec ctx)]
            (if (:error res)
              [{:type :toast 
                :text (str "Template error: " (str/join ", " (map name (:missing (:error res)))))
                :variant :error}]
              (let [new-ctx (merge ctx {k (:match res)} (:groups res))]
                (recur (rest keys-to-eval) new-ctx)))))))))

(ns coagula.schema
  "Malli schema for grimoire.edn and a humanized error formatter."
  (:require [clojure.string :as str]
            [malli.core     :as m]
            [malli.error    :as me]))

(def Projection
  [:or
   [:enum :text :html]
   [:tuple [:enum :attr :prop] :string]])

(def Input
  [:or
   [:map {:closed true}
    [:css :string]
    [:multi {:optional true} :boolean]
    [:take  {:optional true} Projection]]
   [:map {:closed true}
    [:url [:enum :current]]]
   [:map {:closed true}
    [:modal :string]
    [:default {:optional true} :string]
    [:description {:optional true} :string]]
   [:map {:closed true}
    [:clipboard [:enum :read]]]
   [:map {:closed true}
    [:static :string]]])

(def Transform
  [:or
   [:map {:closed true}
    [:regex :keyword]
    [:pattern :string]]
   [:map {:closed true}
    [:lookup :keyword]
    [:map [:map-of :any :any]]
    [:default {:optional true} :any]]
   [:map {:closed true}
    [:dedupe :keyword]]
   [:map {:closed true}
    [:join :keyword]
    [:separator :string]
    [:prefix {:optional true} :string]]
   [:map {:closed true}
    [:replace :keyword]
    [:pattern :string]
    [:with :string]]
   [:map {:closed true}
    [:split :keyword]
    [:separator :string]]
   [:map {:closed true}
     [:template :string]]
   [:map {:closed true}
     [:config_lookup [:vector [:or :string :keyword]]]]
   [:map {:closed true}
     [:config_keys [:vector [:or :string :keyword]]]]
   [:map {:closed true}
     [:upcase :keyword]]
   [:map {:closed true}
     [:downcase :keyword]]
   [:map {:closed true}
     [:filter :keyword]
     [:prefix-of :keyword]]])

(def Output
  [:or
   [:map {:closed true}
    [:clipboard :keyword]]
   [:map {:closed true}
    [:toast :keyword]]
   [:map {:closed true}
    [:fill :keyword]
    [:css :string]]])

(def Trigger
  [:or
   [:map {:closed true}
    [:keybind :string]]
   [:map {:closed true}
    [:manual :boolean]]])

(def Flow
  [:map {:closed true}
   [:name :keyword]
   [:trigger Trigger]
   [:inputs {:optional true} [:map-of :keyword Input]]
   [:transforms {:optional true} [:map-of :keyword Transform]]
   [:outputs [:vector {:min 1} Output]]])

(def Page
  [:map {:closed true}
   [:url :string]
   [:inputs {:optional true} [:map-of :keyword Input]]
   [:transforms {:optional true} [:map-of :keyword Transform]]
   [:flows [:vector {:min 1} Flow]]])

(def Config
  [:map
   [:pages [:vector Page]]])

(defn valid?
  [config]
  (m/validate Config config))

(defn ^:private explain-data
  [config]
  (m/explain Config config))

(defn ^:private path->string
  [path]
  (if (empty? path)
    "(root)"
    (->> path
         (map (fn [p]
                (cond
                  (keyword? p) (str ":" (name p))
                  (number? p)  (str "[" p "]")
                  :else        (pr-str p))))
         (str/join " > "))))

(defn ^:private flatten-humanized
  [node]
  (letfn [(walk [node path]
            (cond
              (string? node)
              [[path node]]

              (and (sequential? node) (every? string? node))
              [[path (str/join "; " node)]]

              (map? node)
              (mapcat (fn [[k v]] (walk v (conj path k))) node)

              (sequential? node)
              (apply concat
                     (map-indexed (fn [i v] (walk v (conj path i))) node))

              :else nil))]
    (walk node [])))

(defn humanize
  [config]
  (when-let [explained (explain-data config)]
    (let [humanized (me/humanize explained)]
      (->> (flatten-humanized humanized)
           (map (fn [[path msg]]
                  {:path    (path->string path)
                   :message msg}))
           (into [])))))

(defn humanize-as-string
  [config]
  (when-let [issues (humanize config)]
    (->> issues
         (map (fn [{:keys [path message]}]
                (str "  " path " — " message)))
         (str/join "\n"))))

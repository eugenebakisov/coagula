(ns coagula.schema
  "Malli schema for grimoire.edn and a humanized error formatter.

   Maps are intentionally `:closed` for the MVP: typos in keys
   (`:templats`, `:extarctions`) become hard errors instead of silent
   ignores. This is the right tradeoff while there is no full UI
   editor -- it surfaces user mistakes loudly. Once the popup grows
   into a structured editor that prevents typos at source, we can
   relax to open maps to make the format extensible without churn."
  (:require [clojure.string :as str]
            [malli.core     :as m]
            [malli.error    :as me]))

;; ---------------------------------------------------------------------------
;; Schemas
;;
;; A Projection is the second axis of an extraction descriptor: given a
;; DOM node, *what* should we read from it? Default is :text.
;;
;;   :text                  textContent.trim() of the element.
;;   :html                  innerHTML.
;;   [:attr  "name"]        getAttribute("name") -- the literal markup value.
;;   [:prop  "name"]        element[name] -- the resolved JS property
;;                          (e.g. element.href returns the absolute URL,
;;                          while [:attr "href"] returns the raw value).
;; ---------------------------------------------------------------------------

(def Projection
  [:or
   [:enum :text :html]
   [:tuple [:enum :attr :prop] :string]])

(def Extraction
  [:or
   [:map {:closed true}
    [:source [:enum :current-url]]]
   [:map {:closed true}
    [:selector :string]
    [:multi {:optional true} :boolean]
    [:take  {:optional true} Projection]]])

(def Template
  [:map {:closed true}
   [:name    :keyword]
   [:keybind :string]
   [:body    :string]])

(def Page
  [:map {:closed true}
   [:pattern     :string]
   [:extractions [:map-of :keyword Extraction]]
   [:templates   [:vector {:min 1} Template]]])

(def Config
  [:map {:closed true}
   [:pages [:vector Page]]])

;; ---------------------------------------------------------------------------
;; Validation + humanization
;; ---------------------------------------------------------------------------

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
  "Walk the nested structure produced by m/humanize and emit a flat seq
   of `[path-vec message-string]` pairs.

   m/humanize hangs strings at the leaves and intermediate sequence/map
   nodes for multi-error contexts."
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
  "Return a vector of `{:path \"...\" :message \"...\"}` for the given
   config, or nil if the config is valid."
  [config]
  (when-let [explained (explain-data config)]
    (let [humanized (me/humanize explained)]
      (->> (flatten-humanized humanized)
           (map (fn [[path msg]]
                  {:path    (path->string path)
                   :message msg}))
           (into [])))))

(defn humanize-as-string
  "One-line-per-issue rendering, suitable for console.warn or a popup
   status pane. Returns nil for valid configs."
  [config]
  (when-let [issues (humanize config)]
    (->> issues
         (map (fn [{:keys [path message]}]
                (str "  " path " — " message)))
         (str/join "\n"))))

(ns coagula.template
  "Template Engine (per PRD §Modules.4).

   Wraps a Selmer-like renderer. Responsibilities:
     * Parse a template body to discover referenced variables.
     * Classify each variable as required (used unguarded) or optional
       (only inside `{% if %}`).
     * Validate an extraction map against required variables.
     * Render."
  (:require [clojure.set    :as set]
            [clojure.string :as str]))

;; ---------------------------------------------------------------------------
;; Variable discovery
;; ---------------------------------------------------------------------------

(def ^:private var-re
  "Captures every {{ identifier }} in the template body."
  #"\{\{\s*([A-Za-z_][A-Za-z0-9_-]*)\s*\}\}")

(def ^:private if-block-re
  "Captures the body of every {% if X %}...{% endif %} block."
  #"(?s)\{%\s*if\s+[^%]+%\}(.*?)\{%\s*endif\s*%\}")

(defn ^:private vars-in
  [body]
  (->> (re-seq var-re body)
       (map (comp keyword second))
       set))

(defn classify-vars
  "Return {:required #{...} :optional #{...}} for the template body.

   A variable is :optional if every occurrence is inside an `{% if %}`
   block, :required otherwise."
  [body]
  (let [optional-bodies (->> (re-seq if-block-re body) (map second))
        optional        (apply set/union (map vars-in optional-bodies))
        body-without-optional
        (str/replace body if-block-re "")
        required        (vars-in body-without-optional)]
    {:required required
     :optional (set/difference optional required)}))

;; ---------------------------------------------------------------------------
;; Validation + render
;; ---------------------------------------------------------------------------

(defn validate
  "Returns nil if all required keys present, else {:missing #{...}}."
  [body extractions]
  (let [{:keys [required]} (classify-vars body)
        present  (->> extractions
                      (keep (fn [[k v]]
                              (when (some? v) k)))
                      set)
        missing  (set/difference required present)]
    (when (seq missing) {:missing missing})))

(def ^:private if-tag-re
  #"(?s)\{%\s*if\s+([A-Za-z_][A-Za-z0-9_-]*)\s*%\}(.*?)\{%\s*endif\s*%\}")

(def ^:private else-tag-re
  #"(?s)(.*?)\{%\s*else\s*%\}(.*)")

(defn ^:private split-else
  [inner]
  (if-let [m (re-matches else-tag-re inner)]
    [(nth m 1) (nth m 2)]
    [inner ""]))

(defn ^:private render-ifs
  "Resolve every {% if x %}...{% endif %} block, with optional {% else %}."
  [body extractions]
  (str/replace body if-tag-re
               (fn [[_ ident inner]]
                 (let [v (get extractions (keyword ident))
                       [true-body false-body] (split-else inner)]
                   (if (and (some? v) (not (and (sequential? v) (empty? v)))
                            (not (and (string? v) (str/blank? v))))
                     true-body
                     false-body)))))

(defn ^:private render-vars
  [body extractions]
  (str/replace body var-re
               (fn [[_ ident]]
                 (let [v (get extractions (keyword ident))]
                   (cond
                     (nil? v)        ""
                     (sequential? v) (str/join ", " v)
                     :else           (str v))))))

(defn render
  "Render `body` against the extractions map.
   Returns {:ok rendered} or {:error {:missing #{...}}}."
  [body extractions]
  (if-let [err (validate body extractions)]
    {:error err}
    {:ok (-> body
             (render-ifs extractions)
             (render-vars extractions))}))

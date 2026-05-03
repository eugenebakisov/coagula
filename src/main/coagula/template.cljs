(ns coagula.template
  "Template Engine (per PRD §Modules.4).

   Wraps a Selmer-like renderer. Responsibilities:
     * Parse a template body to discover referenced variables.
     * Classify each variable as required (used unguarded) or optional
       (only inside `{% if %}`).
     * Validate an extraction map against required variables.
     * Render.

   ---------------------------------------------------------------
   TODO: dependency choice for the rendering engine.

   Selmer (yogthos/selmer) is JVM-only. Options:
     1. Port a small subset of Selmer that covers {{var}}, {% if %},
        {% for %} -- enough for the PRD's user stories. Simplest and
        keeps the bundle small.
     2. Pull in `comb` or another tiny CLJS template lib and rebuild
        the syntax expectations on top.
     3. Cross-compile Selmer with a CLJS shim. Non-trivial; some
        filters use Java reflection.

   Decide separately. Until then this namespace exposes the intended
     public surface with stubs."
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

(defn ^:private render-ifs
  "Resolve every {% if x %}...{% endif %} block: keep the inner body if x
   is truthy in extractions, otherwise drop the block entirely.
   This is a deliberate placeholder for proper Selmer support."
  [body extractions]
  (str/replace body if-tag-re
               (fn [[_ ident inner]]
                 (let [v (get extractions (keyword ident))]
                   (if (and (some? v) (not (and (sequential? v) (empty? v))))
                     inner
                     "")))))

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
   Returns {:ok rendered} or {:error {:missing #{...}}}.

   NOTE: temporary minimal implementation. Will be replaced by a Selmer
   subset (see ns docstring TODO)."
  [body extractions]
  (if-let [err (validate body extractions)]
    {:error err}
    {:ok (-> body
             (render-ifs extractions)
             (render-vars extractions))}))

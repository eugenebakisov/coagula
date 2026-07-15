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

(def ^:private block-re #"\{%\s*(.*?)\s*%\}")
;(def ^:private var-re   #"\{\{\s*(\w+)(?:\s*%\s*([^%]*?)\s*%)?\s*\}\}")
(def ^:private var-re #"\{\{\s*([\w-]+)(?:\s*%([^%]*)%)?\s*\}\}")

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


;; var-re matches:
;;   {{ name }}              -> group1="name", group2=nil
;;   {{ name % , % }}        -> group1="name", group2=", "
;;   {{ name %  % }}         -> group1="name", group2=" "  (single space separator)

(def ^:private if-re      #"^if\s+([\w-]+)$")
;; 
;; Allow optional % SEP % after the collection name.
;; Using ([^%]*) to preserve whitespace literally (no trimming).
(def ^:private foreach-re
  #"^foreach\s+([\w-]+)\s+in\s+([\w-]+)(?:\s*%([^%]*)%)?$")

(defn ^:private parse-tag [tag-body]
  (cond
    (re-matches foreach-re tag-body)
    (let [[_ v c sep] (re-matches foreach-re tag-body)]
      [:foreach v c sep])           ;; sep is nil when omitted

    (re-matches if-re tag-body)
    (let [[_ i] (re-matches if-re tag-body)] [:if i])

    (= tag-body "else")  [:else]
    (= tag-body "end")   [:end]
    (= tag-body "endif") [:endif]
    :else nil))

(defn ^:private find-next-tag
  "Find next {{% ... %}} at or after pos in s.
   Returns {:start :end :tag-body} or nil. CLJS-friendly."
  [s pos]
  (let [sub (subs s pos)
        m (re-find block-re sub)]
    (when m
      (let [[whole tag-body] m
            idx (.indexOf sub whole)]
        {:start    (+ pos idx)
         :end      (+ pos idx (count whole))
         :tag-body tag-body}))))

(defn ^:private find-matching-end
  "body is the text AFTER an opening tag. Returns [inner rest-after-end]."
  [body open-kind]
  (let [end-kinds (case open-kind
                    :foreach #{:end}
                    :if      #{:endif :end})]
    (loop [pos 0 depth 1]
      (if-let [{:keys [start end tag-body]} (find-next-tag body pos)]
        (let [kind (first (parse-tag tag-body))]
          (cond
            (#{:foreach :if} kind)
            (recur end (inc depth))

            (and (end-kinds kind) (= depth 1))
            [(subs body 0 start) (subs body end)]

            (end-kinds kind)
            (recur end (dec depth))

            :else
            (recur end depth)))
        (throw (ex-info "Unclosed block" {:kind open-kind}))))))

(defn ^:private split-top-level-else [body]
  (loop [pos 0 depth 0]
    (if-let [{:keys [start end tag-body]} (find-next-tag body pos)]
      (let [kind (first (parse-tag tag-body))]
        (cond
          (#{:foreach :if} kind) (recur end (inc depth))
          (#{:end :endif}  kind) (recur end (dec depth))
          (and (= kind :else) (zero? depth))
          [(subs body 0 start) (subs body end)]
          :else (recur end depth)))
      [body nil])))

(defn ^:private render-vars [body ctx]
  (str/replace body var-re
               (fn [match]
                 ;; In CLJS, str/replace fn receives the match vector directly
                 ;; (or the whole string if no groups — but we have groups)
                 (let [[_ ident sep] (if (vector? match) match [match])
                       v (get ctx (keyword ident))
                       joiner (or sep ", ")]
                   (cond
                     (nil? v)        ""
                     (sequential? v) (str/join joiner v)
                     :else           (str v))))))

(declare render-body)

(defn ^:private truthy? [v]
  (and (some? v)
       (not (and (sequential? v) (empty? v)))
       (not (and (string? v) (str/blank? v)))))


(defn ^:private render-foreach [var-name coll-name sep inner ctx]
  (let [coll (get ctx (keyword coll-name))]
    (if (sequential? coll)
      (->> coll
           (map (fn [item]
                  (render-body inner (assoc ctx (keyword var-name) item))))
           (str/join (or sep "")))
      "")))

(defn ^:private render-if [ident inner ctx]
  (let [v (get ctx (keyword ident))
        [t f] (split-top-level-else inner)]
    (render-body (if (truthy? v) t (or f "")) ctx)))

(defn ^:private render-body [body ctx]
  (if-let [{:keys [start end tag-body]} (find-next-tag body 0)]
    (let [before (subs body 0 start)
          after  (subs body end)
          tag    (parse-tag tag-body)]
      (case (first tag)
        :foreach
        (let [[_ v c sep] tag
              [inner rest-body] (find-matching-end after :foreach)]
          (str (render-vars before ctx)
               (render-foreach v c sep inner ctx)
               (render-body rest-body ctx)))

        :if
        (let [[_ ident] tag
              [inner rest-body] (find-matching-end after :if)]
          (str (render-vars before ctx)
               (render-if ident inner ctx)
               (render-body rest-body ctx)))

        (throw (ex-info "Unexpected tag" {:tag tag-body}))))
    (render-vars body ctx)))

(defn render [body extractions]
  (try
    {:ok (render-body body extractions)}
    (catch :default e
      {:error {:message (ex-message e) :data (ex-data e)}})))

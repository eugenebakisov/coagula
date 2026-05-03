(ns coagula.url-matcher
  "URL Matcher (per PRD §Modules.5).

   Glob-style matching with two wildcards:
     *   -- a single path segment (no '/')
     **  -- one or more path segments

   Patterns and URLs are compared on the full string. Trailing slashes,
     query strings and fragments are part of the input -- callers normalise
   if they need to."
  (:require [clojure.string :as str]))

(defn ^:private glob->regex
  "Translate a glob pattern into a JS RegExp source.

   Order matters: replace ** before *, escape regex metacharacters, then
   substitute placeholders back."
  [pattern]
  (let [;; Use sentinels that cannot appear in URLs to survive escaping.
        double-star "\u0001"
        single-star "\u0002"
        prepared    (-> pattern
                        (str/replace "**" double-star)
                        (str/replace "*"  single-star))
        escaped     (str/replace prepared
                                 #"[.+?^${}()|\[\]\\]"
                                 #(str "\\" %))]
    (-> escaped
        (str/replace double-star ".*")
        (str/replace single-star "[^/]*"))))

(defn pattern->regex
  "Compile a glob pattern into a JS RegExp anchored at both ends."
  [pattern]
  (js/RegExp. (str "^" (glob->regex pattern) "$")))

(defn match?
  "True if `url` matches the glob `pattern`."
  [pattern url]
  (boolean (.test (pattern->regex pattern) url)))

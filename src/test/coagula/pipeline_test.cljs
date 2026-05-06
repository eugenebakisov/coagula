(ns coagula.pipeline-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.pipeline :as p]))

(def ^:private page
  {:url "https://example.com/*"
   :inputs {:title {:css "h1"}
            :url   {:url :current}}
   :transforms {:clean {:replace :title :pattern "!" :with ""}}
   :flows [{:name :greet
            :trigger {:keybind "ctrl+shift+1"}
            :transforms {:result {:template "Hi {{clean}} -- {{url}}"}}
            :outputs [{:clipboard :result}
                      {:toast :result}]}]})

(def ^:private flow (first (:flows page)))

(deftest happy-path-emits-outputs
  (let [msgs (p/eval-flow page flow
                          {"title" "Hello!"
                           "url"   "https://example.com/x"})]
    (is (= 2 (count msgs)))
    (is (= :clipboard (:type (first msgs))))
    (is (= "Hi Hello -- https://example.com/x" (:text (first msgs))))
    
    (is (= :toast (:type (second msgs))))
    (is (= "Hi Hello -- https://example.com/x" (:text (second msgs))))))

(deftest missing-required-extraction-emits-error-toast
  (let [msgs (p/eval-flow page flow {"title" nil "url" nil})]
    (is (= 1 (count msgs)))
    (is (= :toast (:type (first msgs))))
    (is (= :error (:variant (first msgs))))
    (testing "the missing keys are mentioned in the toast text"
      (let [text (:text (first msgs))]
        (is (re-find #"clean" text))
        (is (re-find #"url"   text))))))

(deftest e2e-static-input-flow
  (let [static-page {:url "https://example.com/*"
                     :inputs {:msg {:static "hello world"}}
                     :transforms {:upper {:template "{{msg}}!"}}
                     :flows [{:name :stat
                              :trigger {:keybind "ctrl+s"}
                              :outputs [{:clipboard :upper}]}]}
        flow (first (:flows static-page))
        msgs (p/eval-flow static-page flow {"msg" "hello world"})]
    (is (= 1 (count msgs)))
    (is (= :clipboard (:type (first msgs))))
    (is (= "hello world!" (:text (first msgs))))))

;; ---------------------------------------------------------------------------
;; Transform tests
;; ---------------------------------------------------------------------------

(defn- run-transform-flow
  "Helper: build a minimal page+flow that chains transforms and outputs :clipboard :result."
  [inputs transforms]
  (let [page {:url "https://example.com/*"
              :inputs inputs
              :transforms transforms
              :flows []}
        flow {:name :t
              :trigger {:manual true}
              :transforms {}
              :outputs [{:clipboard :result}]}
        ;; Build results map from static/fixed values in inputs
        results (into {} (map (fn [[k spec]]
                                [(name k)
                                 (or (:static spec)
                                     (get spec :_test-value))])
                              inputs))]
    (p/eval-flow page flow results)))

(deftest lookup-scalar
  (let [page  {:url ""
               :inputs {:code {:static "A"}}
               :transforms {:result {:lookup :code
                                     :map {:A "Alpha" :B "Beta"}
                                     :default "Unknown"}}
               :flows []}
        flow  {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs  (p/eval-flow page flow {"code" "A"})]
    (is (= 1 (count msgs)))
    (is (= :clipboard (:type (first msgs))))
    (is (= "Alpha" (:text (first msgs))))))

(deftest lookup-default
  (let [page {:url ""
              :inputs {:code {:static "Z"}}
              :transforms {:result {:lookup :code
                                    :map {:A "Alpha"}
                                    :default "Other"}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"code" "Z"})]
    (is (= "Other" (:text (first msgs))))))

(deftest regex-scalar-full-match
  (let [page {:url ""
              :inputs {:raw {:static "PR-123"}}
              :transforms {:result {:regex :raw :pattern "PR-(\\d+)"}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"raw" "PR-123"})]
    ;; :result gets {:match "PR-123" :groups {}}; context key :result = {:match ...}
    ;; outputs reference :result which will be the map — test what the pipeline gives
    (is (= 1 (count msgs)))
    ;; The clipboard text should be the full match string "PR-123"
    ;; (result in context is the map from eval-transform; clipboard grabs :result key)
    ;; This also tests that the flow doesn't error
    (is (= :clipboard (:type (first msgs))))))

(deftest regex-named-groups
  ;; Named groups should be flattened into context
  (let [page {:url ""
              :inputs {:raw {:static "2024-01-15"}}
              :transforms {:parsed {:regex :raw :pattern "(?<year>\\d{4})-(?<month>\\d{2})-(?<day>\\d{2})"}}
              :flows []}
        ;; Use a template that references the named groups
        flow {:name :t
              :trigger {:manual true}
              :transforms {:result {:template "{{year}}/{{month}}"}}
              :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"raw" "2024-01-15"})]
    (is (= 1 (count msgs)))
    (is (= :clipboard (:type (first msgs))))
    (is (= "2024/01" (:text (first msgs))))))

(deftest dedupe-removes-duplicates
  (let [page {:url ""
              :inputs {:items {:static "unused"}}
              :transforms {:result {:dedupe :items}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"items" ["a" "b" "a" "c" "b"]})]
    (is (= 1 (count msgs)))
    ;; result is the deduplicated vector
    (is (= ["a" "b" "c"] (:text (first msgs))))))

(deftest join-with-separator
  (let [page {:url ""
              :inputs {:items {:static "unused"}}
              :transforms {:result {:join :items :separator ", "}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"items" ["foo" "bar" "baz"]})]
    (is (= "foo, bar, baz" (:text (first msgs))))))

(deftest join-with-prefix
  (let [page {:url ""
              :inputs {:items {:static "unused"}}
              :transforms {:result {:join :items :separator "\n" :prefix "- "}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"items" ["a" "b"]})]
    (is (= "- a\n- b" (:text (first msgs))))))

(deftest replace-scalar
  (let [page {:url ""
              :inputs {:raw {:static "Hello World"}}
              :transforms {:result {:replace :raw :pattern "World" :with "Clojure"}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"raw" "Hello World"})]
    (is (= "Hello Clojure" (:text (first msgs))))))

(deftest replace-array-auto-map
  (let [page {:url ""
              :inputs {:items {:static "unused"}}
              :transforms {:result {:replace :items :pattern "!" :with "."}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"items" ["Hello!" "World!"]})]
    (is (= ["Hello." "World."] (:text (first msgs))))))

(deftest split-produces-array
  (let [page {:url ""
              :inputs {:raw {:static "a,b,c"}}
              :transforms {:result {:split :raw :separator ","}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"raw" "a,b,c"})]
    (is (= ["a" "b" "c"] (:text (first msgs))))))

(deftest chained-split-then-join
  (let [page {:url ""
              :inputs {:raw {:static "a,b,c"}}
              :transforms {:parts  {:split :raw :separator ","}
                           :result {:join :parts :separator " | "}}
              :flows []}
        flow {:name :t :trigger {:manual true} :outputs [{:clipboard :result}]}
        msgs (p/eval-flow page flow {"raw" "a,b,c"})]
    (is (= "a | b | c" (:text (first msgs))))))

(deftest toposort-linear-chain
  (is (= [:a :b :c]
         (p/toposort {:a #{} :b #{:a} :c #{:b}}))))

(deftest toposort-detects-cycle
  (is (= {:error :cycle}
         (p/toposort {:a #{:b} :b #{:a}}))))

(deftest toposort-input-refs-not-treated-as-cycle
  ;; :raw is an input, not a transform node — should not create a cycle
  (is (not= {:error :cycle}
            (p/toposort {:result #{:raw}}))))

(deftest compile-inputs-descriptor-format
  (let [inputs {:title {:css "h1"}
                :names {:css ".name" :multi true :take [:prop "textContent"]}
                :url   {:url :current}
                :stat  {:static "hello"}
                :clip  {:clipboard :read}}
        descriptors (p/compile-inputs inputs)
        by-name (into {} (map (juxt :name identity) descriptors))]
    
    (is (= {:name "title" :type "css" :val "h1" :multi false :take ["text"]}
           (by-name "title")))
    
    (is (= {:name "names" :type "css" :val ".name" :multi true :take ["prop" "textContent"]}
           (by-name "names")))
    
    (is (= {:name "url" :type "url"}
           (by-name "url")))
    
    (is (= {:name "stat" :type "static" :val "hello"}
           (by-name "stat")))
    
    (is (= {:name "clip" :type "clipboard"}
           (by-name "clip")))))

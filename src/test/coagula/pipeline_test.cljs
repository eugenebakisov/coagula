(ns coagula.pipeline-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.pipeline :as p]))

(def ^:private page
  {:pattern "https://example.com/*"
   :extractions {:title {:selector "h1"}
                 :url   {:source :current-url}}
   :templates [{:name :greet
                :keybind "ctrl+shift+1"
                :body "Hi {{title}} -- {{url}}"}]})

(def ^:private template (first (:templates page)))

(deftest happy-path-emits-clipboard-and-success-toast
  (let [msgs (p/handle-results page template
                               {"title" "Hello"
                                "url"   "https://example.com/x"})]
    (is (= 2 (count msgs)))
    (is (= :clipboard (:type (first msgs))))
    (is (= "Hi Hello -- https://example.com/x" (:text (first msgs))))
    (is (= :success (:variant (second msgs))))))

(deftest missing-required-extraction-emits-error-toast
  (let [msgs (p/handle-results page template {"title" nil "url" nil})]
    (is (= 1 (count msgs)))
    (is (= :toast (:type (first msgs))))
    (is (= :error (:variant (first msgs))))
    (testing "the missing keys are mentioned in the toast text"
      (let [text (:text (first msgs))]
        (is (re-find #"title" text))
        (is (re-find #"url"   text))))))

;; ---------------------------------------------------------------------------
;; extraction-descriptors -- the wire format sent to the content script
;; ---------------------------------------------------------------------------

(defn ^:private descriptor-for [extractions name]
  (->> (p/extraction-descriptors extractions)
       (some #(when (= (:name %) (clojure.core/name name)) %))))

(deftest descriptor-default-take-is-text
  (is (= ["text"]
         (:take (descriptor-for {:title {:selector "h1"}} :title)))))

(deftest descriptor-take-html
  (is (= ["html"]
         (:take (descriptor-for {:body {:selector ".body" :take :html}} :body)))))

(deftest descriptor-take-attr
  (is (= ["attr" "href"]
         (:take (descriptor-for
                  {:link {:selector "a" :take [:attr "href"]}}
                  :link)))))

(deftest descriptor-take-prop
  (is (= ["prop" "href"]
         (:take (descriptor-for
                  {:link {:selector "a" :take [:prop "href"]}}
                  :link)))))

(deftest descriptor-multi-flag
  (let [d (descriptor-for
            {:names {:selector ".name" :multi true :take [:prop "textContent"]}}
            :names)]
    (is (true? (:multi d)))
    (is (= ["prop" "textContent"] (:take d)))))

(deftest descriptor-source-extraction-has-no-take
  (let [d (descriptor-for {:url {:source :current-url}} :url)]
    (is (= "current-url" (:type d)))
    (is (nil? (:take d)))))

;; ---------------------------------------------------------------------------
;; try-pages-data -- pure data driver for the popup's Try-it pane
;; ---------------------------------------------------------------------------

(def ^:private two-pages-overlap
  [{:pattern "https://github.com/**"
    :extractions {:title {:selector "h1"}}
    :templates [{:name :review :keybind "ctrl+shift+1" :body "first {{title}}"}]}
   {:pattern "https://github.com/**"
    :extractions {:title {:selector "h1"}}
    :templates [{:name :review :keybind "ctrl+shift+1" :body "second {{title}}"}
                {:name :extra  :keybind "ctrl+shift+2" :body "extra {{title}}"}]}])

(deftest try-pages-data-renders-each-template
  (let [results-per-page [{"title" "Hi"} {"title" "Hi"}]
        out (p/try-pages-data two-pages-overlap results-per-page)]
    (is (= 2 (count out)))
    (is (= "first Hi"  (-> out (nth 0) :templates (nth 0) :ok)))
    (is (= "second Hi" (-> out (nth 1) :templates (nth 0) :ok)))
    (is (= "extra Hi"  (-> out (nth 1) :templates (nth 1) :ok)))))

(deftest try-pages-data-marks-shadowed-keybinds-across-pages
  (let [results-per-page [{"title" "x"} {"title" "x"}]
        out (p/try-pages-data two-pages-overlap results-per-page)]
    (testing "first occurrence of a keybind is not shadowed"
      (is (false? (-> out (nth 0) :templates (nth 0) :shadowed))))
    (testing "later occurrence of the same keybind is shadowed"
      (is (true? (-> out (nth 1) :templates (nth 0) :shadowed))))
    (testing "novel keybind on a later page is not shadowed"
      (is (false? (-> out (nth 1) :templates (nth 1) :shadowed))))))

(deftest try-pages-data-surfaces-template-errors
  (let [pages [{:pattern "https://x/*"
                :extractions {:a {:selector "h1"} :b {:selector "h2"}}
                :templates [{:name :greet :keybind "k"
                             :body "{{a}} {{b}}"}]}]
        ;; b is missing
        out (p/try-pages-data pages [{"a" "hi"}])]
    (is (some? (-> out (nth 0) :templates (nth 0) :error)))
    (is (= #{:b} (-> out (nth 0) :templates (nth 0) :error :missing)))))

(deftest try-pages-data-empty-pages-returns-empty-vector
  (is (= [] (p/try-pages-data [] []))))

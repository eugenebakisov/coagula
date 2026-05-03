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

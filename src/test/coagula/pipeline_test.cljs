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

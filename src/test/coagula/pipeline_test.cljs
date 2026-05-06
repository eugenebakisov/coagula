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

(deftest compile-inputs-descriptor-format
  (let [inputs {:title {:css "h1"}
                :names {:css ".name" :multi true :take [:prop "textContent"]}
                :url   {:url :current}
                :stat  {:static "hello"}}
        descriptors (p/compile-inputs inputs)
        by-name (into {} (map (juxt :name identity) descriptors))]
    
    (is (= {:name "title" :type "css" :val "h1" :multi false :take ["text"]}
           (by-name "title")))
    
    (is (= {:name "names" :type "css" :val ".name" :multi true :take ["prop" "textContent"]}
           (by-name "names")))
    
    (is (= {:name "url" :type "url"}
           (by-name "url")))
    
    (is (= {:name "stat" :type "static" :val "hello"}
           (by-name "stat")))))

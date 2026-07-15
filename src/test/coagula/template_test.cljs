(ns coagula.template-test
  (:require [cljs.test :refer [deftest is testing]]
            [coagula.template :as t]))

(deftest render-if-else
  (testing "truthy renders true block"
    (let [{:keys [ok]} (t/render "A{% if x %}B{% else %}\nC{% endif %}D" {:x "hi"})]
      (is (= "ABD" ok))))
  (testing "falsy renders false block"
    (let [{:keys [ok]} (t/render "A{% if x %}B{% else %}C{% endif %}D" {:x nil})]
      (is (= "ACD" ok)))))

(deftest template-tests-from-before
  (is (= {:ok "Hi Hello"} (t/render "Hi {{title}}" {:title "Hello"}))))

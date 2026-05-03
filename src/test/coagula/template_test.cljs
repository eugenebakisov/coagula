(ns coagula.template-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.template :as t]))

(deftest classify-required-vs-optional
  (let [{:keys [required optional]}
        (t/classify-vars
          "Hi {{name}}{% if title %} ({{title}}){% endif %}")]
    (is (= #{:name} required))
    (is (= #{:title} optional))))

(deftest classify-shared-var-counts-as-required
  (testing "variable used both inside and outside an if-block is required"
    (let [{:keys [required optional]}
          (t/classify-vars "{{x}} {% if x %}again{% endif %}")]
      (is (= #{:x} required))
      (is (= #{} optional)))))

(deftest render-with-all-keys
  (is (= {:ok "Hello eugene"}
         (t/render "Hello {{name}}" {:name "eugene"}))))

(deftest render-missing-required-key
  (let [r (t/render "Hello {{name}}" {})]
    (is (contains? r :error))
    (is (= #{:name} (get-in r [:error :missing])))))

(deftest render-missing-optional-key-ok
  (testing "missing optional key currently substitutes empty string"
    (let [r (t/render "x{% if y %}{{y}}{% endif %}" {})]
      (is (= {:ok "x"} r)))))

(deftest render-list-value
  (testing "sequential extraction values are joined"
    (is (= {:ok "a, b, c"}
           (t/render "{{xs}}" {:xs ["a" "b" "c"]})))))

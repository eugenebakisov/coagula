(ns coagula.schema-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.schema :as schema]))

(def ^:private valid-config
  {:pages
   [{:pattern "https://example.com/*"
     :extractions
     {:title       {:selector "h1"}
      :titles      {:selector "h2" :multi true}
      :title-html  {:selector "h1" :take :html}
      :pr-link     {:selector "a.title" :take [:prop "href"]}
      :raw-href    {:selector "a.title" :take [:attr "href"]}
      :current-url {:source :current-url}}
     :templates [{:name :greet :keybind "ctrl+shift+1" :body "Hi"}]}]})

(deftest valid-config-passes
  (is (schema/valid? valid-config))
  (is (nil? (schema/humanize valid-config))))

(deftest projection-variants
  (testing "every documented projection shape is accepted"
    (doseq [proj [:text :html
                  [:attr "href"] [:attr "data-x"]
                  [:prop "href"] [:prop "value"] [:prop "checked"]]]
      (is (schema/valid?
            (assoc-in valid-config
                      [:pages 0 :extractions :title :take]
                      proj))
          (str "should accept :take " (pr-str proj))))))

(deftest projection-bad-tag-rejected
  (is (not (schema/valid?
             (assoc-in valid-config
                       [:pages 0 :extractions :title :take]
                       [:nope "x"])))))

(deftest closed-maps-reject-unknown-keys
  (testing "page level"
    (is (not (schema/valid?
               (assoc-in valid-config [:pages 0 :unknown] true)))))
  (testing "template level"
    (is (not (schema/valid?
               (assoc-in valid-config [:pages 0 :templates 0 :extra] 1)))))
  (testing "extraction level"
    (is (not (schema/valid?
               (assoc-in valid-config
                         [:pages 0 :extractions :title :extra] 1))))))

(deftest empty-pages-vector-allowed
  (is (schema/valid? {:pages []})))

(deftest at-least-one-template-required-per-page
  (is (not (schema/valid?
             (assoc-in valid-config [:pages 0 :templates] [])))))

(deftest source-and-selector-are-mutually-exclusive
  (testing ":source extraction does not accept :selector"
    (is (not (schema/valid?
               (assoc-in valid-config
                         [:pages 0 :extractions :weird]
                         {:source :current-url :selector "x"}))))))

(deftest humanize-returns-paths-and-messages
  (let [issues (schema/humanize
                 (update-in valid-config [:pages 0 :templates 0] dissoc :keybind))]
    (is (seq issues))
    (is (every? #(string? (:path %))    issues))
    (is (every? #(string? (:message %)) issues))))

(deftest humanize-as-string-renders-nil-for-valid
  (is (nil? (schema/humanize-as-string valid-config))))

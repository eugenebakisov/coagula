(ns coagula.schema-test
  (:require [cljs.test :refer [deftest is testing]]
            [coagula.schema :as schema]))

(def valid-config
  {:pages
   [{:url "https://example.com/*"
     :inputs
     {:title       {:css "h1"}
      :titles      {:css "h2" :multi true}
      :title-html  {:css "h1" :take :html}
      :pr-link     {:css "a.title" :take [:prop "href"]}
      :raw-href    {:css "a.title" :take [:attr "href"]}
      :current-url {:url :current}
      :user-input  {:modal "Enter name" :default "Bob"}
      :clip        {:clipboard :read}
      :stat        {:static "hello"}}
     :transforms
     {:team   {:lookup :service :map {"api" "A"} :default "B"}
      :parts  {:regex :title :pattern "(?<team>\\w+)"}
      :unique {:dedupe :titles}
      :joined {:join :titles :separator ", " :prefix "- "}
      :clean  {:replace :title :pattern "x" :with "y"}
      :pieces {:split :title :separator ","}
      :result {:template "Hi {{title}}"}}
     :flows
     [{:name    :greet
       :trigger {:keybind "ctrl+shift+1"}
       :outputs [{:clipboard :result}
                 {:toast :result}
                 {:fill :result :css "#box"}]}]}]})

(deftest valid-config-passes
  (is (schema/valid? valid-config))
  (is (nil? (schema/humanize valid-config))))

(deftest projection-variants
  (testing "every documented projection shape is accepted"
    (doseq [proj [:text
                  :html
                  [:attr "href"]
                  [:attr "data-x"]
                  [:prop "href"]
                  [:prop "value"]
                  [:prop "checked"]]]
      (testing (str "should accept :take " (pr-str proj))
        (is (schema/valid? (assoc-in valid-config [:pages 0 :inputs :title :take] proj))))))

  (testing "bad projection shape is rejected"
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :inputs :title :take] "text"))))
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :inputs :title :take] [:nope "href"]))))
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :inputs :title :take] [:attr]))))))

(deftest closed-maps-reject-unknown-keys
  (testing "at page level"
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :typ] "oops")))))
  (testing "at flow level"
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :flows 0 :typ] "oops")))))
  (testing "at input level"
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :inputs :title :typ] "oops"))))))

(deftest structural-constraints
  (testing "empty pages vector is allowed"
    (is (schema/valid? {:pages []})))
  (testing "missing pages key is rejected"
    (is (not (schema/valid? {}))))
  (testing "empty flows vector is rejected"
    (is (not (schema/valid? (assoc-in valid-config [:pages 0 :flows] []))))))

(deftest humanize-messages
  (testing "returns path and message for invalid map"
    (let [bad-config (assoc-in valid-config [:pages 0 :flows 0 :name] "not-a-keyword")
          issues     (schema/humanize bad-config)]
      (is (= [{:path ":pages > [0] > :flows > [0] > :name" :message "should be a keyword"}]
             issues))))
  (testing "missing required key"
    (let [bad-config (update-in valid-config [:pages 0 :flows 0] dissoc :name)
          issues     (schema/humanize bad-config)]
      (is (= [{:path ":pages > [0] > :flows > [0] > :name" :message "missing required key"}]
             issues)))))

(deftest humanize-as-string-renders-nil-for-valid
  (is (nil? (schema/humanize-as-string valid-config))))


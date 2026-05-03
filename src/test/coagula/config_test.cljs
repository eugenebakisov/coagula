(ns coagula.config-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.config :as config]))

(def ^:private sample
  {:pages
   [{:pattern "https://example.com/*"
     :extractions {:title {:selector "h1"}}
     :templates [{:name :greet
                  :keybind "ctrl+shift+1"
                  :body "Hi {{title}}"}]}]})

(deftest parse-valid
  (let [{:keys [ok error]} (config/parse (pr-str sample))]
    (is (nil? error))
    (is (= sample ok))))

(deftest parse-malformed
  (let [{:keys [error]} (config/parse "{not edn")]
    (is (some? error))))

(deftest parse-wrong-shape
  (let [{:keys [error]} (config/parse (pr-str {:not-pages []}))]
    (is (some? error))))

(deftest serialize-roundtrips
  (let [{:keys [ok]} (config/parse (config/serialize sample))]
    (is (= sample ok))))

(deftest keybinds-for-matching-url
  (let [kbs (config/keybinds-for-url sample "https://example.com/foo")]
    (is (= [{:keybind "ctrl+shift+1" :templateName "greet"}] kbs))))

(deftest keybinds-for-non-matching-url
  (testing "URL matching no pattern yields nil/empty"
    (is (nil? (config/keybinds-for-url sample "https://other.com/")))))

(ns coagula.config-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.config :as config]))

(def ^:private sample
  {:pages
   [{:url "https://example.com/*"
     :inputs {:title {:css "h1"}}
     :flows [{:name :greet
              :trigger {:keybind "ctrl+shift+1"}
              :outputs [{:toast :title}]}]}]})

(deftest parse-valid
  (let [{:keys [ok error]} (config/parse (pr-str sample))]
    (is (nil? error))
    (is (= sample ok))))

(deftest parse-malformed-edn-classified-as-read
  (let [{:keys [error]} (config/parse "{not edn")]
    (is (= :read error))))

(deftest parse-wrong-top-level-shape-classified-as-schema
  (testing "missing :pages"
    (let [{:keys [error issues message]} (config/parse (pr-str {:not-pages []}))]
      (is (= :schema error))
      (is (seq issues))
      (is (string? message)))))

(deftest parse-typo-in-key-rejected-by-closed-map
  (testing "flws (sic) at page level"
    (let [bad (assoc-in sample [:pages 0 :flws] [])
          {:keys [error issues]} (config/parse (pr-str bad))]
      (is (= :schema error))
      (is (some #(re-find #"flws" (:path %)) issues)))))

(deftest parse-flow-missing-required-key
  (let [bad (update-in sample [:pages 0 :flows 0] dissoc :trigger)
        {:keys [error issues]} (config/parse (pr-str bad))]
    (is (= :schema error))
    (is (some #(re-find #"trigger" (:path %)) issues))))

(deftest serialize-roundtrips
  (let [{:keys [ok]} (config/parse (config/serialize sample))]
    (is (= sample ok))))

(deftest flows-for-matching-url
  (let [pages (config/pages-for-url sample "https://example.com/foo")
        flows (mapcat :flows pages)]
    (is (= 1 (count flows)))
    (is (= :greet (:name (first flows))))))

(def ^:private multi-match-config
  {:pages
   [{:url "https://example.com/*"
     :flows [{:name :a :trigger {:keybind "ctrl+shift+1"} :outputs [{:toast :x}]}]}
    {:url "https://**"
     :flows [{:name :b :trigger {:keybind "ctrl+shift+2"} :outputs [{:toast :x}]}]}
    {:url "https://other.com/*"
     :flows [{:name :c :trigger {:keybind "ctrl+shift+3"} :outputs [{:toast :x}]}]}]})

(deftest pages-for-url-returns-all-matches-in-order
  (let [pages (config/pages-for-url multi-match-config "https://example.com/foo")]
    (is (= 2 (count pages)))
    (is (= "https://example.com/*" (:url (first pages))))
    (is (= "https://**"            (:url (second pages))))))

(deftest pages-for-url-empty-when-no-match
  (is (= [] (config/pages-for-url multi-match-config "ftp://nope/"))))

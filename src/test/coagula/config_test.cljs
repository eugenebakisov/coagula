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
  (testing "templats (sic) at page level"
    (let [bad (assoc-in sample [:pages 0 :templats] [])
          {:keys [error issues]} (config/parse (pr-str bad))]
      (is (= :schema error))
      (is (some #(re-find #"templats" (:path %)) issues)))))

(deftest parse-template-missing-required-key
  (let [bad (update-in sample [:pages 0 :templates 0] dissoc :keybind)
        {:keys [error issues]} (config/parse (pr-str bad))]
    (is (= :schema error))
    (is (some #(re-find #"keybind" (:path %)) issues))))

(deftest parse-extraction-bad-projection
  (testing "scalar in :take where projection expected"
    (let [bad (assoc-in sample [:pages 0 :extractions :title :take] :nope)
          {:keys [error]} (config/parse (pr-str bad))]
      (is (= :schema error)))))

(deftest serialize-roundtrips
  (let [{:keys [ok]} (config/parse (config/serialize sample))]
    (is (= sample ok))))

(deftest keybinds-for-matching-url
  (let [kbs (config/keybinds-for-url sample "https://example.com/foo")]
    (is (= [{:keybind "ctrl+shift+1" :templateName "greet"}] kbs))))

(deftest keybinds-for-non-matching-url
  (testing "URL matching no pattern yields nil/empty"
    (is (nil? (config/keybinds-for-url sample "https://other.com/")))))

(def ^:private multi-match-config
  {:pages
   [{:pattern "https://example.com/*"
     :extractions {:title {:selector "h1"}}
     :templates [{:name :a :keybind "ctrl+shift+1" :body "first"}]}
    {:pattern "https://**"
     :extractions {:title {:selector "h2"}}
     :templates [{:name :b :keybind "ctrl+shift+2" :body "second"}]}
    {:pattern "https://other.com/*"
     :extractions {:title {:selector "h1"}}
     :templates [{:name :c :keybind "ctrl+shift+3" :body "third"}]}]})

(deftest pages-for-url-returns-all-matches-in-order
  (let [pages (config/pages-for-url multi-match-config "https://example.com/foo")]
    (is (= 2 (count pages)))
    (is (= "https://example.com/*" (:pattern (first pages))))
    (is (= "https://**"             (:pattern (second pages))))))

(deftest pages-for-url-empty-when-no-match
  (is (= [] (config/pages-for-url multi-match-config "ftp://nope/"))))

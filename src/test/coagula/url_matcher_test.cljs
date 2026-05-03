(ns coagula.url-matcher-test
  (:require [cljs.test :refer-macros [deftest is testing]]
            [coagula.url-matcher :as m]))

(deftest exact-match
  (is (m/match? "https://example.com/foo" "https://example.com/foo")))

(deftest non-match
  (is (not (m/match? "https://example.com/foo" "https://example.com/bar"))))

(deftest single-star-segment
  (testing "* matches a single segment"
    (is (m/match? "https://github.com/*/pulls"
                  "https://github.com/eugene/pulls"))
    (is (not (m/match? "https://github.com/*/pulls"
                       "https://github.com/eugene/repo/pulls")))))

(deftest double-star-multi-segment
  (testing "** matches across slashes"
    (is (m/match? "https://github.com/**"
                  "https://github.com/eugene/repo/pulls/1"))
    (is (m/match? "https://**/pulls/*"
                  "https://github.com/eugene/repo/pulls/1"))))

(deftest regex-metacharacters-are-escaped
  (is (m/match? "https://example.com/a.b" "https://example.com/a.b"))
  (is (not (m/match? "https://example.com/a.b" "https://example.com/aXb"))))

(deftest query-and-fragment-are-significant
  (is (not (m/match? "https://example.com/foo"
                     "https://example.com/foo?x=1")))
  (is (m/match? "https://example.com/foo*"
                "https://example.com/foo?x=1")))

(ns coagula.chrome-mocks
  "In-memory shims for the chrome.* APIs we touch.

   Loaded as a shadow-cljs `:preload` for the :dev build so it runs before
   any coagula.* namespace that might call into chrome.*. The goal is not
   fidelity -- it is enough surface area to drive the SW logic from a REPL.

   Inspect / poke the mock state from the REPL via `state` below:

     (require '[coagula.chrome-mocks :as m])
     @m/state
     (m/dispatch! {:type \"keybinds\" :url \"https://example.com\"})")

(defonce state
  (atom {:storage            {}
         :messages           []        ;; log of messages sent SW -> CS
         :listeners          []        ;; CS -> SW handlers (we play the role of CS)
         :tabs               {}        ;; tab-id -> {:url ...}
         :storage-listeners  []}))     ;; chrome.storage.onChanged handlers

;; ---------------------------------------------------------------------------
;; chrome.storage.local
;; ---------------------------------------------------------------------------

(defn ^:private storage-get [^js keys-array]
  (js/Promise.resolve
    (let [ks (into [] keys-array)
          s  (:storage @state)]
      (clj->js (select-keys s ks)))))

(defn ^:private storage-set [^js obj]
  (let [new-entries (js->clj obj :keywordize-keys false)
        old-storage (:storage @state)]
    (swap! state update :storage merge new-entries)
    ;; Fire storage.onChanged listeners with Chrome-style changes object
    (let [changes (reduce-kv
                    (fn [acc k v]
                      (let [old-val (get old-storage k)]
                        (assoc acc k {:oldValue old-val :newValue v})))
                    {} new-entries)]
      (doseq [listener (:storage-listeners @state)]
        (listener (clj->js changes) "local")))
    (js/Promise.resolve)))

;; ---------------------------------------------------------------------------
;; chrome.runtime onMessage
;; ---------------------------------------------------------------------------

(defn ^:private add-listener [f]
  (swap! state update :listeners conj f))

(defn dispatch!
  "Simulate a content-script -> SW message. Returns a Promise resolving
   to whatever the listener calls send-response with."
  ([msg] (dispatch! msg #js {:tab #js {:id 1 :url "https://example.com"}}))
  ([msg sender]
   (js/Promise.
     (fn [resolve _reject]
       (let [listeners (:listeners @state)
             responded (atom false)
             send      (fn [resp]
                         (when-not @responded
                           (reset! responded true)
                           (resolve resp)))]
         (doseq [l listeners]
           (l (clj->js msg) sender send))
         ;; If no listener responded synchronously, resolve to nil after
         ;; a tick so REPL callers don't hang.
         (js/setTimeout #(send nil) 0))))))

;; ---------------------------------------------------------------------------
;; chrome.tabs sendMessage / get
;; ---------------------------------------------------------------------------

(defn ^:private tabs-send-message [tab-id msg cb]
  (swap! state update :messages conj {:tab-id tab-id
                                      :msg    (js->clj msg :keywordize-keys true)})
  (when cb (cb #js {})))

(defn ^:private tabs-get [tab-id cb]
  (cb (clj->js (get-in @state [:tabs tab-id]
                       {:id tab-id :url "https://example.com"}))))

;; ---------------------------------------------------------------------------
;; Install
;; ---------------------------------------------------------------------------

(defn ^:private add-storage-listener [f]
  (swap! state update :storage-listeners conj f))

(defn ^:private install! []
  (let [chrome
        #js {:storage  #js {:local     #js {:get storage-get
                                            :set storage-set}
                            :onChanged #js {:addListener add-storage-listener}}
             :runtime  #js {:onMessage   #js {:addListener add-listener}
                            :sendMessage (fn [msg cb]
                                           (-> (dispatch! (js->clj msg :keywordize-keys true))
                                               (.then (fn [r] (when cb (cb r))))))}
             :tabs     #js {:sendMessage tabs-send-message
                            :get         tabs-get}
             :action   #js {:setBadgeText (fn [_])}
             :notifications #js {:create (fn [_]) }}]
    (set! (.-chrome js/globalThis) chrome)))

(install!)

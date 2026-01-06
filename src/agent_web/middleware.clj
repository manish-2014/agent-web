(ns agent-web.middleware
  "Ring helpers that inject shared resources into the request map."
  (:require [clojure.tools.logging :as log]
            [ring.util.codec :as codec]
            [clojure.pprint        :refer [pprint]]
            ))





(defn wrap-stores
  "Attach DB stores *and* WebSocket helpers to the request."
  [handler workflow-store conversation-store ws-send! connected-uids]
  (fn [request]
    (handler (assoc request
               :workflow-store     workflow-store
               :conversation-store conversation-store
               :ws-send!           ws-send!
               :connected-uids     connected-uids))))

(defn get-user-id [ring-req]
  ;; ① the client-id you injected into the query string
  (let[uid (or
             (get-in ring-req [:session :uid])
             (get-in ring-req [:params :client-id])
               ;; ② fall back to any uid you keep in the session

               (-> ring-req :params (get "client-id"))
               )

       _ (log/info "get-user-id client-id from Ring request:" (get-in ring-req [:params :client-id]))
       _ (log/info "get-user-idclient-id from session:" (get-in ring-req [:session :uid]) )
       ]
    (log/info "get-user-id user-id-fn called  → returning uid:" uid)
    uid ))




(defn ensure-client-id
  "Ring middleware that guarantees :client-id (keyword) exists in :params and sesion"
  [handler]
  (fn [req]
    (let [session (:session req)
          uid     (or (:uid session) (str (java.util.UUID/randomUUID)))
          params  (assoc (into {} (:params req)) :client-id uid)]
      (-> req
          (assoc :params params)
          (assoc :session (assoc session :uid uid))
          handler))))



#_(defn wrap-user-id
  "Generate a persistent random UUID for each browser (stored in Ring session)."
  [handler]
  (fn [req]
    (let [session (or (:session req) {})
          uid     (or (:uid session) (str (java.util.UUID/randomUUID)))
          req'    (assoc req :session (assoc session :uid uid))
          resp    (handler req')]
      (assoc resp :session (assoc (:session resp session) :uid uid)))))


(defn wrap-request-logging-partialize
  "Ring middleware that prints the entire request map with
   clojure.tools.logging/info, then passes control to `handler`."
  [message handler]
  (fn [req]
    ;; --- log the request -----------------------------------
    (log/info message ": ─── Start Incoming Ring request ─────────────────────")
    ;; pretty-print in one block so it’s easy to read
    (binding [*print-length*  40    ;; shorten very long seqs
              *print-level*   6]
      (log/info (with-out-str (pprint req))))
    (log/info message ": ─── End Incoming Ring request ─────────────────────")
    ;; --------------------------------------------------------
    (handler req)))

(defn get-custom-token [req]
  (let [ret (or
              ;; 1. Check the standard HTMX form field as a KEYWORD (This is what was missing)
              (get-in req [:params :__anti-forgery-token])

              ;; 2. Fallbacks
              (get-in req [:params "__anti-forgery-token"]) ;; String version
              (get-in req [:headers "x-csrf-token"])        ;; Header version
              (get-in req [:headers "x-xsrf-token"])        ;; Alternate header
              (get-in req [:params :csrf-token])
              (get-in req [:params "csrf-token"]))]
    (log/info "get-custom-token returning:" ret)
    ret))

(defn wrap-query-params-only
  "Add :query-params and merged :params derived from the query-string,
   without touching the request body."
  [handler]
  (fn [req]
    (let [qs      (:query-string req)
          qparams (if (seq qs) (codec/form-decode qs) {})]
      (handler (cond-> req
                       (seq qs) (merge {:query-params qparams
                                        :params       (merge (:params req {}) qparams)}))))))
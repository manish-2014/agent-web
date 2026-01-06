(ns agent-web.ws
  (:require [compojure.core :refer [GET POST routes]]
            [com.stuartsierra.component :as component]
            [taoensso.sente :as sente]


    ;[agent-web.packers.string :as p]
            [agent-web.middleware :as mw]
            [taoensso.sente.server-adapters.http-kit :refer [get-sch-adapter]]
    ;[cognitect.transit :as transit]
            [taoensso.sente.packers.transit :as sente-transit]
            [agent-web.packers.dynamic-packer :as dynamic-packer]
            [clojure.tools.logging :as log]))

;; ─────────────────────────────────────────────────────────────
;; Helpers
;; ─────────────────────────────────────────────────────────────


(defn ensure-client-id [req]
  (let [cid (or (get-in req [:params :client-id])
                (get-in req [:params "client-id"])
                (str (java.util.UUID/randomUUID)))
        ;; Properly decode the CSRF token from query params
        csrf-token (or (get-in req [:params :csrf-token])
                       (get-in req [:params "csrf-token"]))]
    (log/info "WS handshake – incoming params =" (:params req) "→ cid =" cid)
    (-> req
        (assoc  :params       (assoc (into {} (:params req))
                                :client-id cid
                                :csrf-token csrf-token)) ; ensure it's in params
        (update :query-params assoc "client-id" cid)
        (update :query-string #(if (and % (re-find #"client-id=" %))
                                 %
                                 (str (when % (str % "&"))
                                      "client-id=" cid))))))

;; ─────────────────────────────────────────────────────────────
;; Component
;; ─────────────────────────────────────────────────────────────
(defrecord WSServer
  [ring-handler ch-recv send! connected-uids router-stop]
  component/Lifecycle

  (start [this]
    (let [
          my-packer (sente-transit/get-transit-packer)
          ; dynamic-packer (dynamic-packer/get-packer)
          {:keys [ajax-get-or-ws-handshake-fn
                  ajax-post-fn
                  ch-recv send-fn connected-uids]}
          (sente/make-channel-socket-server!
            (get-sch-adapter)
            {

             :packer :edn
             :user-id-fn (fn [ring-req]
                           (let [uid (get-in ring-req [:params :client-id])]
                             (log/info "WSServer user-id-fn returning uid:" uid)
                             uid))
             :csrf-token-fn (fn [ring-req]
                        (log/info "--------------")
                        (log/info "WSServer CSRF token check for Ring request :" ring-req)
                        (mw/get-custom-token ring-req))

             })]

      ;; keep connected-uids fresh
      (let [router-stop (sente/start-chsk-router! ch-recv
                                                  (fn [event-msg]
                                                    (log/info "Received event:" (:event event-msg)
                                                    (log/info "Full event-msg:" event-msg)
                                                              )) )]
        (log/info "Starting WSServer – route /ui/ws active")

        (assoc this
          :ring-handler
          (routes
            ;; ── GET (WebSocket handshake) ───────────────────────
            (GET "/ui/ws" req
              (let [req'  (ensure-client-id req)
                    sess-token (get-in req' [:session :anti-forgery-token])
                    qs-token   (get-in req' [:params  :csrf-token])
                    resp  (ajax-get-or-ws-handshake-fn req')]
                ;(log/info "Full session:" (:session req'))
                ;(log/info "Full params:" (:params req'))
                (log/info "CSRF check – session token =" sess-token    "qs token =" qs-token)
                (log/info "WS handshake" {:session (:session req') :params (:params req')})
                (log/info "WS handshake → response =" resp)
                ; (log/info "full req " (pr-str req')) ;; <─ added
                ;; <─ added
                resp))

            ;; ── POST (Ajax fallback) ────────────────────────────
            (POST "/ui/ws" req
              (let [req'  (ensure-client-id req)
                    resp  (ajax-post-fn req')]
                (log/info "WS ajax → response =" resp)       ;; <─ added
                resp)))

          :ch-recv        ch-recv
          :send!          send-fn
          :connected-uids connected-uids
          :router-stop    router-stop))))

  (stop [this]
    (when-let [stop router-stop] (stop))
    (dissoc this :ring-handler :ch-recv :send! :connected-uids :router-stop)))

(defn new-ws-server [] (map->WSServer {}))

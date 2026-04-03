(ns agent-web.handler
  (:require
    ;; ───────── system & middleware ─────────
    [agent-web.component  :as sys]               ; Component system
    [agent-web.middleware :refer [wrap-stores wrap-request-logging-partialize wrap-query-params-only]]  ; new file above

    ;; ───────── domain code used by the API ─────────
    [agent-web.business.projects  :as projects]
    [agent-web.business.sessions  :as sessions]
    [agent-web.business.tasks     :as tasks]
    [ring.middleware.session       :refer [wrap-session]]
    [ring.middleware.anti-forgery  :refer [wrap-anti-forgery]]
    ;; ───────── routing / ring utils ─────────
    [com.stuartsierra.component :as component]
    [compojure.core  :refer [routes defroutes context GET POST PATCH DELETE]]
    [compojure.route :as route]
    [ring.util.response :as resp]
    [ring.middleware.cookies       :refer [wrap-cookies]]
    [ring.middleware.params          :refer [wrap-params]]
    [ring.middleware.keyword-params  :refer [wrap-keyword-params]]
    [ring.middleware.session.memory :refer [memory-store]]


    [ring.middleware.json :as middleware]
    [ring.middleware.session       :refer [wrap-session]]
    [ring.middleware.anti-forgery  :refer [wrap-anti-forgery
                                           ]]
    [clojure.tools.logging :as log]
    [agent-web.ui.routes :refer [ui-routes]]))

;; ─────────────────────────────────────────────
;;  Bootstrap the Component system once
;; ─────────────────────────────────────────────
(defonce ^:private system*
         (delay (component/start (sys/new-app))))

(defn- app-component [] @system*)

;; ─────────────────────────────────────────────
;;  REST API routes
;; ─────────────────────────────────────────────
(defroutes api-routes
           (context "/api" []
             (GET "/" []
               (resp/response {:message "Welcome to the agent-web API"}))

             ;; ─── Projects ──────────────────────────
             (POST "/projects" {:keys [body params workflow-store]}
               (let [payload (if (map? body) body params)
                     new-id  (projects/create-project workflow-store payload)] ;; 1. Capture ID
                 (-> (str new-id) ;; 2. ✅ FIX: Convert UUID to String
                     resp/response
                     (resp/status 201)
                     ;; 3. Optional: Add HTMX Redirect to send user to the new project page
                     (resp/header "HX-Redirect" (str "/ui/projects/" new-id)))))

             (GET    "/projects"                {ws :workflow-store}
               (resp/response (projects/list-projects ws)))

             (GET    "/projects/:project-id"    [project-id :as {ws :workflow-store}]
               (resp/response (projects/get-project ws project-id)))

             (PATCH  "/projects/:project-id/state" [project-id :as {body :body ws :workflow-store}]
               (projects/update-project-state ws project-id (:state body))
               (-> (resp/response nil) (resp/status 204)))

             (POST   "/projects/:project-id/submit" [project-id :as {ws :workflow-store}]
               (projects/submit-project ws project-id)
               (-> (resp/response nil) (resp/status 202)))

             ;; ─── Sessions ─────────────────────────

             (POST "/domains/:domain-id/sessions"
                   [domain-id :as {body :body cs :conversation-store}]
               (-> (sessions/start-session cs body)
                   resp/response
                   (resp/status 201)))

             (POST   "/sessions/:session-id/messages" [session-id :as {body :body cs :conversation-store}]
               (log/info "API: Appending message to session" session-id "with body:" body)
               (sessions/append-message cs session-id body)
               (-> (resp/response nil) (resp/status 201)))

             (POST   "/sessions/:session-id/finalize" [session-id :as {cs :conversation-store}]
               (sessions/finalize-session cs session-id)
               (-> (resp/response nil) (resp/status 204)))

             ;; ─── Tasks ────────────────────────────


             ;; ─── Deletes ──────────────────────────
             (DELETE "/projects/:project-id" [project-id :as {ws :workflow-store}]
               (projects/delete-project ws project-id)
               (-> (resp/response nil) (resp/status 204)))

             #_(DELETE "/messages/:message-id" [message-id :as {ws :workflow-store}]
               (sessions/delete-message ws message-id)
               (-> (resp/response nil) (resp/status 204)))

             (route/not-found "Not Found")))

;; ─────────────────────────────────────────────
;;  Combined routes
;; ─────────────────────────────────────────────
(defonce ^:private combined-routes*
  (delay
    (routes
      ;; ① WebSocket/SSE handshake routes
      (:ring-handler (:ws-server (app-component)))
      ;; ② UI + API
      ui-routes
      api-routes)))

(defn combined-routes
  [req]
  ((force combined-routes*) req))

;; ─────────────────────────────────────────────
;;  Ring handler stack (exported)
;; ─────────────────────────────────────────────



;; --- agent-web/handler.clj ---------------------------------
(defonce ^:private app*
  (delay
    (let [{:keys [workflow-store conversation-store ws-server]} (app-component)
          {:keys [ring-handler send! connected-uids]} ws-server
          session-store (ring.middleware.session.memory/memory-store)

          csrf-error-handler
          (fn [req]
            (log/error "CSRF Fail! Params:" (:params req))
            {:status 403 :body "CSRF Check Failed"})]

      ;; ─────────────────────────────────────────────────────────────
      ;; 1️⃣ WebSocket Handler (Hit First)
      ;; ─────────────────────────────────────────────────────────────
      (let [ws-handler
            (-> (routes
                  (GET  "/ui/ws"  req (ring-handler req))
                  (POST "/ui/ws"  req (ring-handler req)))
                ;; Order: Bottom -> Top
                agent-web.middleware/ensure-client-id
                (wrap-session {:store session-store})
                wrap-keyword-params
                wrap-query-params-only  ;; WS doesn't consume body
                wrap-cookies)]

        ;; ─────────────────────────────────────────────────────────────
        ;; 2️⃣ UI + API Handler (Hit Last)
        ;; ─────────────────────────────────────────────────────────────
        (let [ui-api-handler
              (-> (routes ui-routes api-routes)
                  ;; ▼ 9. Check Cookies
                  wrap-cookies

                  ;; ▼ 8. Security Check (Has access to parsed, keywordized params)
                  (wrap-anti-forgery {:error-handler csrf-error-handler
                                      :read-token agent-web.middleware/get-custom-token})

                  ;; ▼ 7. Convert String keys "foo" -> Keywords :foo
                  wrap-keyword-params

                  ;; ▼ 6. Parse Body (e.g. form-data) -> Params map
                  wrap-params

                  ;; ▼ 5. App Middleware
                  agent-web.middleware/ensure-client-id
                  (wrap-session {:store session-store})
                  (wrap-stores workflow-store conversation-store send! connected-uids)

                  ;; ▼ 4. JSON Handling
                  (middleware/wrap-json-body {:keywords? true})
                  middleware/wrap-json-response)]

          ;; ─────────────────────────────────────────────────────────────
          ;; 3️⃣ SSE Handler (Special Case)
          ;; ─────────────────────────────────────────────────────────────
          (let [sse-handler
                (-> (routes (GET "/ui/sse/:client-id" [] agent-web.ui.routes/sse-handler))
                    agent-web.middleware/ensure-client-id
                    (wrap-session {:store session-store})
                    wrap-keyword-params
                    wrap-query-params-only
                    wrap-cookies)]

            ;; ─────────────────────────────────────────────────────────────
            ;; 4️⃣ Master Router
            ;; ─────────────────────────────────────────────────────────────
            (routes
              (GET "/" [] (resp/redirect "/ui/"))
              ws-handler
              sse-handler
              ui-api-handler)))))))

(defn app
  [req]
  ((force app*) req))

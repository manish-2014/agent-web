(ns agent-web.ui.routes
  (:require
    [compojure.core               :refer :all]
    [selmer.parser                :as selmer]
    [clojure.java.io              :as io]
    [clojure.string               :as str]
    [ring.util.response           :as resp]
    [clojure.tools.logging        :as log]
    [ring.middleware.anti-forgery :as csrf]
    [taoensso.sente :as sente ]
    [ring.util.codec :as codec]
    [cheshire.core                 :as json]
    [agent-web.business.projects  :as projects]
    [agent-web.business.sessions  :as sessions]
    [agent-web.business.tasks     :as tasks]
    [agent-web.business.domains   :as domains]
    [agent-web.business.organizations :as organizations]
    [agent-web.business.solutions  :as solutions]
    [agent-web.business.components :as components]
    [agent-web.business.repositories :as repositories]
    [agent-web.business.llm-models :as llm-models]
    [agent-web.business.llm-controller :as llm-controller]
    [org.httpkit.server           :as httpkit])
  (:import
    (java.time LocalDateTime ZoneId)
    (java.time.format DateTimeFormatter)))

;; ────────────────────────────────────────────────────────────
;;  Constants & helpers
;; ────────────────────────────────────────────────────────────
;; Point Selmer at resources/templates and disable its dev-cache
(selmer/set-resource-path! (io/resource "templates"))
(selmer/cache-off!)

(def PAGE-SIZE 10)

(def ^DateTimeFormatter iso-date
  (DateTimeFormatter/ofPattern "yyyy-MM-dd"))

(defn humanize-state [s]
  (cond
    (keyword? s) (-> s name str/capitalize)
    (string?  s) (str/capitalize s)
    :else        "—"))

(defn parse-int [s default-val]
  (try (Integer/parseInt s)
       (catch Exception _ default-val)))

(defn parse-int-or-nil [s]
  (let [v (str/trim (or s ""))]
    (when (seq v)
      (Integer/parseInt v))))

(defn parse-long [s]
  (try (Long/parseLong s)
       (catch Exception _ nil)))

(defn parse-decimal [s]
  (let [v (str/trim (or s ""))]
    (when (seq v)
      (bigdec v))))

(defn parse-datetime-local [s]
  (let [v (str/trim (or s ""))]
    (when (seq v)
      (-> (LocalDateTime/parse v)
          (.atZone (ZoneId/systemDefault))
          (.toInstant)))))

(defn format-date [ts]
  (when ts
    (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") ts)))

(defn format-datetime [ts]
  (when ts
    (.format (java.text.SimpleDateFormat. "yyyy-MM-dd HH:mm") ts)))

(defn format-datetime-local [ts]
  (when ts
    (.format (java.text.SimpleDateFormat. "yyyy-MM-dd'T'HH:mm") ts)))

(defn render [tpl ctx] (selmer/render-file tpl ctx))

;; ------------------------------------------------------------
;;  DB-row → UI maps + fragment render helpers (unchanged)
;; ------------------------------------------------------------

(defn db-row->ui-row [{:keys [project_id title state created_at]}]
  {:project_id project_id
   :title      title
   :state      (humanize-state state)
   :created_at (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-msg->ui-msg [{:keys [message_id role content created_at]}]
  {:message_id message_id
   :role       (str/capitalize role)
   :content    content
   :created_at (.format (java.text.SimpleDateFormat. "yyyy-MM-dd HH:mm")
                        created_at)})

(defn db-task->ui-row [{:keys [task_id title state created_at]}]
  {:task_id   task_id
   :title     title
   :state     (humanize-state state)
   :created_at (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-session->ui-row [{:keys [session_id model_id user_id solution_id started_at]}]
  {:session_id session_id
   :model_id   model_id
   :user_id    user_id
   :solution_id solution_id
   :started_at (when started_at
                 (.format (java.text.SimpleDateFormat. "yyyy-MM-dd HH:mm") started_at))})

(defn db-domain->ui-row [{:keys [domain_id name description state created_at]}]
  {:domain_id   domain_id
   :name        name
   :description description
   :state       (humanize-state state)
   :created_at  (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-organization->ui-row [{:keys [org_id name description created_at]}]
  {:org_id      org_id
   :name        name
   :description description
   :created_at  (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-solution->ui-row [{:keys [solution_id name description state created_at]}]
  {:solution_id solution_id
   :name        name
   :description description
   :state       (humanize-state state)
   :created_at  (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-component->ui-row [{:keys [component_id name description state created_at]}]
  {:component_id component_id
   :name         name
   :description  description
   :state        (humanize-state state)
   :created_at   (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-repository->ui-row [{:keys [repo_id git_url default_branch description created_at]}]
  {:repo_id        repo_id
   :git_url        git_url
   :default_branch default_branch
   :description    description
   :created_at     (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") created_at)})

(defn db-model->ui-row
  [{:keys [model_id provider model_name model_version model_family status
           context_window_tokens max_output_tokens created_at]}]
  {:model_id model_id
   :provider provider
   :model_name model_name
   :model_version model_version
   :model_family model_family
   :status status
   :context_window_tokens context_window_tokens
   :max_output_tokens max_output_tokens
   :created_at (format-date created_at)})

(defn model->form
  [model]
  (-> model
      (update :context_window_tokens #(when % (str %)))
      (update :max_output_tokens #(when % (str %)))
      (update :default_temperature #(when % (str %)))
      (update :default_top_p #(when % (str %)))
      (update :created_at format-date)))

(defn db-pricing->ui-row
  [{:keys [pricing_id model_id currency input_per_1m_tokens output_per_1m_tokens
           cached_input_per_1m_tokens cache_write_per_1m_tokens effective_from effective_to]}]
  {:pricing_id pricing_id
   :model_id model_id
   :currency currency
   :input_per_1m_tokens input_per_1m_tokens
   :output_per_1m_tokens output_per_1m_tokens
   :cached_input_per_1m_tokens cached_input_per_1m_tokens
   :cache_write_per_1m_tokens cache_write_per_1m_tokens
   :effective_from effective_from
   :effective_to effective_to
   :effective_window (str (or (format-date effective_from) "-")
                          " -> "
                          (or (format-date effective_to) "-"))})

(defn pricing->form
  [pricing]
  (-> pricing
      (update :input_per_1m_tokens #(when % (str %)))
      (update :output_per_1m_tokens #(when % (str %)))
      (update :cached_input_per_1m_tokens #(when % (str %)))
      (update :cache_write_per_1m_tokens #(when % (str %)))
      (assoc :effective_from_input (format-datetime-local (:effective_from pricing)))
      (assoc :effective_to_input (format-datetime-local (:effective_to pricing)))))


;-----------------------

(defn render-row
  [{:keys [role content created_at]}]
  (render "fragments/message_row.html"
                 {:role (str/capitalize role)
                  :content content
                  :created_at (.format (java.text.SimpleDateFormat.
                                         "yyyy-MM-dd HH:mm") created_at)}))


;-----------------------
;;  SSE connection store & message queue
;-----------------------

(def sse-connections (atom {}))
(def message-queue (atom {}))

(defn render-session-fragment [ws project-id client-id]
  ;; If wrap-anti-forgery is in the stack, this var is bound to a String
  (let [
        raw-csrf csrf/*anti-forgery-token*
        ;csrf     (codec/url-encode raw-csrf)
        ;csrf csrf/*anti-forgery-token*
        ; _ (log/info "render-session-fragment called with project-id" project-id     "and encoded CSRF token:" csrf) ; debug log
        _ (log/info "render-session-fragment called with project-id" project-id
                    "and raw CSRF token:" raw-csrf)
        ] ; or @csrf/*anti-forgery-token*
    (if-let [session (first (sessions/list-sessions ws project-id))]
      (let [msgs (map db-msg->ui-msg
                      (sessions/list-messages ws (:session_id session)))]
        (render "fragments/session.html"
                {:project-id project-id
                 :cid client-id
                 :session    (assoc session :csrf raw-csrf)
                 :messages   msgs
                 :csrf       raw-csrf}))
      (render "fragments/session.html"
              {:project-id project-id
               :session    nil
               :cid client-id
               :messages   []
               :csrf       raw-csrf}))))





(defn render-tasks-fragment
  [ws project-id]
  (let [raw (tasks/list-tasks ws project-id)     ; delegate to business ns
        rows (map db-task->ui-row raw)]
    (render "fragments/tasks.html" {:rows rows})))


(defn render-project-fragment [ws {:keys [limit offset]}]
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-row->ui-row
                     (projects/list-projects ws {:limit limit :offset offset}))
        ctx     {:rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/projects.html" ctx)))

(defn render-domains-fragment [ws {:keys [limit offset]}]
  "Render paginated domains list fragment"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-domain->ui-row
                     (domains/list-domains ws {:limit limit :offset offset}))
        ctx     {:rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/domains.html" ctx)))

(defn render-organizations-fragment [ws {:keys [limit offset]}]
  "Render paginated organizations list fragment"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-organization->ui-row
                     (organizations/list-organizations ws {:limit limit :offset offset}))
        ctx     {:rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/organizations.html" ctx)))

(defn render-organization-domains-fragment [ws org-id {:keys [limit offset]}]
  "Render paginated domains list fragment for an organization"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-domain->ui-row
                     (organizations/list-domains-by-org ws org-id {:limit limit :offset offset}))
        ctx     {:org_id      org-id
                 :rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/organization_domains.html" ctx)))

;; ------------------------------------------------------------
;;  ───────────────  HANDLERS grouped by concern  ─────────────
;; ------------------------------------------------------------
(defn make-crumbs [& items]
  "Helper to create breadcrumb vector.
   Items should be pairs of [label url].
   If url is nil, it is the current page (unlinked)."
  (map (fn [[label url]] {:label label :url url}) items))
;;; ── Project handlers ───────────────────────────────────────

(defn home-page [_] (render "home.html" {}))
(defn help-page [_] (render "help.html" {}))
(defn about-page [_] (render "about.html" {}))
(defn new-project-page [_] (defn new-project-page [_]
                             (render "project_new.html"
                                     {:csrf csrf/*anti-forgery-token*})) )
(defn projects-shell [_]
  (render "projects.html"
          {:breadcrumbs (make-crumbs ["Projects" nil])}))

(defn domains-shell [_]
  (render "domains.html"
          {:breadcrumbs (make-crumbs ["Domains" nil])}))

(defn new-domain-fragment [_]
  "Render new domain form fragment"
  (-> (render "domain_new.html" {:csrf csrf/*anti-forgery-token*})
      resp/response
      (resp/content-type "text/html")))

(defn create-domain!
  "Handle domain creation form submission (full page redirect)"
  [{{:strs [org-id name description state]} :form-params
    ws :workflow-store}]
  (try
    (let [domain-input {:org-id org-id
                        :name name
                        :description description
                        :state (keyword state)
                        :meta {}}
          _ (domains/create-domain ws domain-input)]
      (-> (resp/response "")
          (resp/status 200)
          (assoc-in [:headers "HX-Redirect"] "/ui/domains")))
    (catch Exception e
      (log/error "Failed to create domain:" (.getMessage e))
      (-> (str "Error creating domain: " (.getMessage e))
          resp/response
          (resp/status 400)))))


(defn create-domain-fragment!
  "Handle domain creation form submission (fragment return)"
  [{{:strs [org-id name description state]} :form-params
    ws :workflow-store}]
  (try
    ;; Validate UUID format before calling DB to provide better error
    (let [_ (java.util.UUID/fromString org-id) ;; Will throw if invalid
          domain-input {:org-id org-id
                        :name name
                        :description description
                        :state (keyword state)
                        :meta {}}
          _ (domains/create-domain ws domain-input)]
      (-> (render-domains-fragment ws {:limit 10 :offset 0})
          resp/response
          (resp/content-type "text/html")))
    (catch IllegalArgumentException e
      ;; Specific catch for bad UUIDs
      (log/error "Invalid UUID format for Org ID:" org-id)
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error:</strong> Organization ID must be a valid UUID."
               "</div>")
          resp/response
          (resp/status 200))) ;; Return 200 so HTMX renders the error
    (catch Exception e
      (log/error "Failed to create domain:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error creating domain:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200))))) ;; Return 200 so HTMX renders the error
;;; ── Organization handlers ───────────────────────────────────────

(defn organizations-shell [_]
  (render "organizations.html"
          {:breadcrumbs (make-crumbs ["Organizations" nil])}))

(defn new-organization-page [_]
  "Render new organization form page"
  (render "organization_new.html" {:csrf csrf/*anti-forgery-token*}))

(defn create-organization!
  "Handle organization creation form submission"
  [{{:strs [name description]} :form-params
    ws :workflow-store}]
  (try
    (let [org-input {:name name
                     :description description
                     :meta {}}
          _ (organizations/create-organization ws org-input)]
      (-> (resp/response "")
          (resp/status 200)
          (assoc-in [:headers "HX-Redirect"] "/ui/organizations")))
    (catch Exception e
      (log/error "Failed to create organization:" (.getMessage e))
      (-> (str "Error creating organization: " (.getMessage e))
          resp/response
          (resp/status 400)))))

(defn organization-detail
  [{ws :workflow-store
    {org-id :org-id} :params
    headers :headers}]
  (if-let [org (organizations/get-organization ws org-id)]
    (let [org-ui (db-organization->ui-row org)
          ;; Define Breadcrumbs here
          crumbs (make-crumbs ["Organizations" "/ui/organizations"]
                              [(:name org) nil])
          ctx {:organization org-ui
               :org_id org-id
               :breadcrumbs crumbs} ;; Pass crumbs to context
          htmx? (get headers "hx-request")]
      (if htmx?
        (render "fragments/organization_detail_body.html" ctx)
        (render "organization_detail.html" ctx)))
    (-> (resp/response "Organization not found")
        (resp/status 404))))

(defn organizations-fragment
  "Handler for organizations list fragment with pagination"
  [{ws :workflow-store {l "limit" o "offset"} :query-params}]
  (-> (render-organizations-fragment ws
                                     {:limit  (parse-int l PAGE-SIZE)
                                      :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn organization-domains-fragment
  "Handler for organization domains list fragment with pagination"
  [{ws :workflow-store
    {org-id :org-id} :params
    {l "limit" o "offset"} :query-params}]
  (-> (render-organization-domains-fragment ws org-id
                                            {:limit  (parse-int l PAGE-SIZE)
                                             :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn new-domain-for-org-fragment
  "Render new domain form fragment for an organization"
  [{ws :workflow-store
    {org-id :org-id} :params}]
  (if (organizations/get-organization ws org-id)
    (-> (render "domain_for_org.html"
                {:csrf csrf/*anti-forgery-token*
                 :org_id org-id})
        resp/response
        (resp/content-type "text/html"))
    (-> (resp/response "Organization not found")
        (resp/status 404))))

(defn create-domain-for-org!
  "Handle domain creation for an organization form submission"
  [{{:strs [org-id name description state]} :form-params
    ws :workflow-store
    {org-id-param :org-id} :params}]
  (try
    (let [org-id (or org-id-param org-id)
          domain-input {:org-id org-id
                        :name name
                        :description description
                        :state (keyword state)
                        :meta {}}
          _ (domains/create-domain ws domain-input)]
      (-> (render-organization-domains-fragment ws org-id {:limit 10 :offset 0})
          resp/response
          (resp/content-type "text/html")))
    (catch Exception e
      (log/error "Failed to create domain:" (.getMessage e))
      (-> (str "Error creating domain: " (.getMessage e))
          resp/response
          (resp/status 400)))))

(defn projects-fragment
  [{ws :workflow-store {l "limit" o "offset"} :query-params}]
  (-> (render-project-fragment ws
                               {:limit  (parse-int l PAGE-SIZE)
                                :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn domains-fragment
  "Handler for domains list fragment with pagination"
  [{ws :workflow-store {l "limit" o "offset"} :query-params}]
  (-> (render-domains-fragment ws
                               {:limit  (parse-int l PAGE-SIZE)
                                :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn project-shell
  [{ws :workflow-store
    {pid :project-id} :params}]
  (let [project (projects/get-project ws pid)]
    (resp/response
      (render "project_detail.html"
              {:project-id pid
               :title      (:title project)
               :breadcrumbs (make-crumbs ["Projects" "/ui/projects"]
                                         [(:title project) nil])}))))


(defn delete-project!
  [{{pid :project-id} :params ws :workflow-store}]
  (projects/delete-project ws pid)
  (-> (resp/response "")
      (resp/status 200)
      (assoc-in [:headers "HX-Redirect"] "/ui/projects")))

;;; ── Session handlers ───────────────────────────────────────
(defn create-session!
  "Handler for the 'New Session' button.
   Creates a session in the DB, then renders the chat interface fragment."
  [{{pid :project-id} :params
    ws :workflow-store
    {:keys [client-id]} :params
    :as req}]
  (log/info "create-session! called for project" pid)

  ;; 1. Create the session in the DB with default settings
  (sessions/start-session ws (java.util.UUID/fromString pid)
                          {:planner-model "gpt-4"
                           :planner-params {:max_tokens 1000}})

  ;; 2. Immediately render the 'session fragment'
  ;;    (This replaces the 'New Session' button with the Chat UI)
  (-> (render-session-fragment ws pid client-id)
      resp/response
      (resp/content-type "text/html")))

(defn session-fragment
  [{ {:keys [project-id client-id]} :params
    ws :workflow-store :as req}]
  (log/info "session-fragment called for project-id" project-id ", client id is" client-id)
  (-> (render-session-fragment ws project-id client-id)
      resp/response
      (resp/content-type "text/html")))



(defn send-html-fragment-to-client
  "Send a fragment to the client by queuing it for polling.
   The fragment is a string of HTML that will be inserted into the DOM."
  [client-id html-fragment]
  (log/info "Queuing message for client:" client-id)
  (swap! message-queue update client-id (fn [messages]
                                          (conj (or messages []) html-fragment))))

(defn append-message!
  "POST /ui/sessions/:session-id/messages
   ▸ Trigger LLM response
   ▸ Return refreshed fragment"

  [{{sid :session-id}           :params                      ;    :params, then inside it bind key :session-id → sid.
    {:keys [ client-id]}        :params                      ;    :params, then inside it bind key :client-id → client-id.
    {:strs [content role]}      :form-params                ;:form-params; because its keys are strings, use {:strs […]} to bind "content" and "role" → content, role.
    session                     :session                    ;Bind the whole Ring session map to session.
    cs                          :conversation-store         ; Bind the DI-injected conversation-store component to cs.
    ws-send!                    :ws-send!                   ;Bind the WebSocket send function to ws-send!.
    connected-uids              :connected-uids}]           ;Bind the atom of currently connected client IDs to connected-uids.
  (let [session-id (java.util.UUID/fromString sid)
        user-message (or content "")
        preview (subs user-message 0 (min 50 (count user-message)))]
    (log/info "append-message! called for session" sid ", client id is" client-id
              "with content:" preview
              "and role:" role)
    (log/info "append-message! session data:" (pr-str session))
    (log/info "append-message!  sending to client" client-id
              "a ping message to test WebSocket connection")
    (log/info " in sync ws-send type is" (type ws-send!) ", value is" (pr-str ws-send!))

    ;; 2️⃣  Kick off async LLM response
    (log/info " immediate reply for session" sid
              "→ scheduling LLM response")

    (future
      (try
        (let [chat-session (sessions/get-session cs session-id)
              user-id (:user_id chat-session)
              ai-response (llm-controller/gen-ai-response cs session-id user-id user-message)]
          (send-html-fragment-to-client client-id
                                        (render-row {:role "Assistant"
                                                     :content ai-response
                                                     :created_at (java.util.Date.)})))
        (catch Exception e
          (log/error e "LLM response failed for session" sid)
          (send-html-fragment-to-client client-id
                                        (render-row {:role "Assistant"
                                                     :content "Sorry, I ran into an error generating a response."
                                                     :created_at (java.util.Date.)})))))

    ;; 3️⃣  Return updated fragment for immediate UX refresh
    (let [msg {:role (or role "user") :content user-message
               :token-in 0 :token-out 0  :created_at (java.util.Date.)}
          row-html (render-row msg)]

      (-> row-html
          resp/response
          (resp/content-type "text/html"))
      )))


(defn delete-message!
  [{{mid :message-id} :params cs :conversation-store}]
  (sessions/delete-message cs mid)
  (-> (resp/response nil) (resp/status 204)))

;;; ── Session detail handlers ─────────────────────────────────────

(defn session-detail-shell
  [{ws :workflow-store
    cs :conversation-store
    {session-id :session-id client-id :client-id} :params}]
  (if-let [session (sessions/get-session cs session-id)]
    (let [domain (domains/get-domain ws (:domain_id session))
          solution (when-let [sid (:solution_id session)]
                     (solutions/get-solution ws sid))
          components-list (when-let [sid (:solution_id session)]
                            (components/list-components ws sid))
          component (when-let [cid (:component_id session)]
                      (first (filter #(= (str (:component_id %)) (str cid)) components-list)))
          repository (when-let [rid (:repo_id session)]
                       (repositories/get-repository ws rid))
          models (sessions/list-models cs)
          model (when-let [mid (:model_id session)]
                  (first (filter #(= (str (:model_id %)) (str mid)) models)))
          org (when domain (organizations/get-organization ws (:org_id domain)))
          user (sessions/current-user)
          crumbs (->> (make-crumbs ["Organizations" "/ui/organizations"]
                                   [(:name org) (when org (str "/ui/organizations/" (:org_id domain)))]
                                   [(:name domain) (when domain (str "/ui/domains/" (:domain_id domain)))]
                                   [(:name solution) nil])
                      (remove (fn [crumb] (nil? (:label crumb)))))
          messages (map db-msg->ui-msg
                        (sessions/list-messages cs (:session_id session)))
          model-label (if model
                        (str (:model_family model) " / " (:model_name model))
                        "Not selected")
          solution-name (or (:name solution) "Not selected")
          component-name (or (:name component) "Not selected")
          repo-detail (or (:git_url repository) "Not selected")]
      (render "session_detail.html"
              {:session session
               :client_id client-id
               :user user
               :messages messages
                :breadcrumbs crumbs
                :csrf csrf/*anti-forgery-token*
               :started_at (when-let [ts (:started_at session)]
                             (.format (java.text.SimpleDateFormat. "yyyy-MM-dd HH:mm") ts))
               :model_label model-label
               :solution_name solution-name
               :component_name component-name
               :repo_detail repo-detail}))
    (-> (resp/response "Session not found")
        (resp/status 404))))

;;; ── Task handlers ──────────────────────────────────────────

(defn task-detail
  [{{tid :task-id} :params ws :workflow-store}]
  (let [task (first (tasks/list-tasks ws {:task_id tid}))]
    (resp/response (render "task_detail.html" {:task task}))))

(defn tasks-fragment
  [{{pid :project-id} :params ws :workflow-store}]
  (-> (render-tasks-fragment ws pid)
      resp/response
      (resp/content-type "text/html")))

;;; ── Solution handlers ───────────────────────────────────────

(defn render-solutions-fragment [ws domain-id {:keys [limit offset]}]
  "Render paginated solutions list fragment"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-solution->ui-row
                     (solutions/list-solutions ws domain-id {:limit limit :offset offset}))
        ctx     {:domain_id   domain-id
                 :rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/solutions.html" ctx)))

(defn solutions-shell
  [{ws :workflow-store {domain-id :domain_id} :params}]
  (if-let [domain (domains/get-domain ws domain-id)]
    (let [org (organizations/get-organization ws (:org_id domain))
          crumbs (make-crumbs ["Organizations" "/ui/organizations"]
                              [(:name org) (str "/ui/organizations/" (:org_id domain))]
                              [(:name domain) nil])]
      (render "solutions.html"
              {:domain_id domain-id
               :domain_name (:name domain)
               :breadcrumbs crumbs}))
    (-> (resp/response "Domain not found")
        (resp/status 404))))

(defn domain-detail-shell
  [{ws :workflow-store {domain-id :domain_id} :params}]
  (if-let [domain (domains/get-domain ws domain-id)]
    (let [org (organizations/get-organization ws (:org_id domain))
          crumbs (make-crumbs ["Organizations" "/ui/organizations"]
                              [(:name org) (str "/ui/organizations/" (:org_id domain))]
                              [(:name domain) nil])]
      (render "domain_detail.html"
              {:domain_id domain-id
               :domain_name (:name domain)
               :breadcrumbs crumbs}))
    (-> (resp/response "Domain not found")
        (resp/status 404))))

(defn domain-solutions-tab
  [{_ :workflow-store {domain-id :domain_id} :params}]
  (-> (render "fragments/domain_solutions_tab.html" {:domain_id domain-id})
      resp/response
      (resp/content-type "text/html")))

(defn domain-sessions-tab
  [{_ :workflow-store {domain-id :domain_id} :params}]
  (-> (render "fragments/domain_sessions_tab.html" {:domain_id domain-id})
      resp/response
      (resp/content-type "text/html")))

(defn domain-sessions-fragment
  [{ws :workflow-store
    cs :conversation-store
    {domain-id :domain_id} :params
    {solution-id "solution-id"} :query-params}]
  (let [solutions-raw (solutions/list-solutions ws domain-id)
        solutions-list (map (fn [s] (update s :solution_id str)) solutions-raw)
        selected-solution-id (or solution-id (some-> solutions-list first :solution_id))
        sessions-raw (when selected-solution-id
                       (sessions/list-sessions-for-solution
                         cs domain-id selected-solution-id))
        sessions-list (map db-session->ui-row sessions-raw)]
    (-> (render "fragments/domain_sessions.html"
                {:domain_id domain-id
                 :solutions solutions-list
                 :selected_solution_id selected-solution-id
                 :rows sessions-list})
        resp/response
        (resp/content-type "text/html"))))

(defn domain-new-session-fragment
  [{ws :workflow-store
    cs :conversation-store
    {domain-id :domain_id} :params
    {solution-id "solution-id" component-id "component-id"} :query-params}]
  (let [solutions-raw (solutions/list-solutions ws domain-id)
        solutions-list (map (fn [s] (update s :solution_id str)) solutions-raw)
        selected-solution-id (or solution-id (some-> solutions-list first :solution_id))
        models-raw (sessions/list-models cs)
        models-list (map (fn [m] (update m :model_id str)) models-raw)
        components-raw (when selected-solution-id
                         (components/list-components ws selected-solution-id))
        components-list (map (fn [c] (update c :component_id str)) components-raw)
        selected-component-id (when (and component-id (not (str/blank? component-id)))
                                component-id)
        repositories-raw (when selected-component-id
                           (repositories/list-repositories ws selected-component-id))
        repositories-list (map (fn [r] (update r :repo_id str)) repositories-raw)
        user (sessions/current-user)]
    (-> (render "fragments/domain_session_new.html"
                {:domain_id domain-id
                 :solutions solutions-list
                 :selected_solution_id selected-solution-id
                 :models models-list
                 :components components-list
                 :selected_component_id selected-component-id
                 :repositories repositories-list
                 :user user
                 :csrf csrf/*anti-forgery-token*})
        resp/response
        (resp/content-type "text/html"))))

(defn repository-options-fragment
  [{ws :workflow-store
    {component-id "component-id"} :query-params}]
  (let [repositories-raw (when (and component-id (not (str/blank? component-id)))
                           (repositories/list-repositories ws component-id))
        repositories-list (map (fn [r] (update r :repo_id str)) repositories-raw)]
    (-> (render "fragments/repository_options.html"
                {:repositories repositories-list})
        resp/response
        (resp/content-type "text/html"))))

(defn create-domain-session!
  [{{:strs [domain-id solution-id model-id component-id repo-id user-id]} :form-params
    ws :workflow-store
    cs :conversation-store}]
  (let [fallback-user (sessions/current-user)
        effective-user-id (or (when-not (str/blank? user-id) user-id)
                              (:user_id fallback-user))
        component-id (when-not (str/blank? component-id) component-id)
        repo-id (when-not (str/blank? repo-id) repo-id)
        session-input {:domain-id domain-id
                       :solution-id solution-id
                       :model-id model-id
                       :user-id effective-user-id}
        session-input (if (and component-id repo-id)
                        (assoc session-input
                               :component-id component-id
                               :repo-id repo-id)
                        session-input)]
    (try
      (sessions/start-session cs session-input)
      (let [solutions-raw (solutions/list-solutions ws domain-id)
            solutions-list (map (fn [s] (update s :solution_id str)) solutions-raw)
            sessions-list (map db-session->ui-row
                               (sessions/list-sessions-for-solution cs domain-id solution-id))]
        (-> (render "fragments/domain_sessions.html"
                    {:domain_id domain-id
                     :solutions solutions-list
                     :selected_solution_id solution-id
                     :rows sessions-list})
            resp/response
            (resp/content-type "text/html")))
      (catch Exception e
        (log/error "Failed to create chat session:" (.getMessage e))
        (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
                 "<strong>Error creating session:</strong> " (.getMessage e)
                 "</div>")
            resp/response
            (resp/status 200))))))

(defn solutions-fragment
  [{ws :workflow-store {domain-id :domain_id} :params {l "limit" o "offset"} :query-params}]
  (-> (render-solutions-fragment ws domain-id
                                {:limit  (parse-int l PAGE-SIZE)
                                 :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn new-solution-fragment
  [{ws :workflow-store {domain-id :domain_id} :params}]
  (if (domains/get-domain ws domain-id)
    (-> (render "fragments/solution_new.html"
                {:csrf csrf/*anti-forgery-token*
                 :domain_id domain-id})
        resp/response
        (resp/content-type "text/html"))
    (-> (resp/response "Domain not found")
        (resp/status 404))))

(defn create-solution-fragment!
  [{{:strs [domain-id name description state]} :form-params
    ws :workflow-store}]
  (try
    (let [solution-input {:domain-id domain-id
                          :name name
                          :description description
                          :state (keyword state)
                          :meta {}}
          result (solutions/create-solution ws solution-input)]
      (-> (resp/response "")
          (resp/status 200)
          (assoc-in [:headers "HX-Redirect"] (str "/ui/solutions/" result "/components"))))
    (catch Exception e
      (log/error "Failed to create solution:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error creating solution:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

;;; ── Component handlers ───────────────────────────────────────

(defn render-components-fragment [ws solution-id {:keys [limit offset]}]
  "Render paginated components list fragment"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-component->ui-row
                     (components/list-components ws solution-id {:limit limit :offset offset}))
        ctx     {:solution_id solution-id
                 :rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/components.html" ctx)))

(defn components-shell
  [{ws :workflow-store {solution-id :solution_id} :params}]
  (if-let [solution (solutions/get-solution ws solution-id)]
    (let [domain (domains/get-domain ws (:domain_id solution))
          org (organizations/get-organization ws (:org_id domain))
          crumbs (make-crumbs ["Organizations" "/ui/organizations"]
                              [(:name org) (str "/ui/organizations/" (:org_id domain))]
                              [(:name domain) (str "/ui/domains/" (:domain_id domain))]
                              [(:name solution) nil])]
      (render "components.html"
              {:solution_id solution-id
               :solution_name (:name solution)
               :domain_id (:domain_id solution)
               :domain_name (:name domain)
               :breadcrumbs crumbs}))
    (-> (resp/response "Solution not found")
        (resp/status 404))))

(defn components-fragment
  [{ws :workflow-store {solution-id :solution_id} :params {l "limit" o "offset"} :query-params}]
  (-> (render-components-fragment ws solution-id
                                  {:limit  (parse-int l PAGE-SIZE)
                                   :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn new-component-fragment
  [{ws :workflow-store {solution-id :solution_id} :params}]
  (if (solutions/get-solution ws solution-id)
    (-> (render "fragments/component_new.html"
                {:csrf csrf/*anti-forgery-token*
                 :solution_id solution-id})
        resp/response
        (resp/content-type "text/html"))
    (-> (resp/response "Solution not found")
        (resp/status 404))))

(defn create-component-fragment!
  [{{:strs [solution-id name description state]} :form-params
    ws :workflow-store}]
  (try
    (let [component-input {:solution-id solution-id
                           :name name
                           :description description
                           :state (keyword state)
                           :meta {}}
          _ (components/create-component ws component-input)]
      (-> (render-components-fragment ws solution-id {:limit 10 :offset 0})
          resp/response
          (resp/content-type "text/html")))
    (catch Exception e
      (log/error "Failed to create component:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error creating component:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

;;; ── Repository handlers ───────────────────────────────────────

(defn render-repositories-fragment [ws component-id {:keys [limit offset]}]
  "Render paginated repositories list fragment"
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-repository->ui-row
                     (repositories/list-repositories ws component-id {:limit limit :offset offset}))
        ctx     {:component_id component-id
                 :rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/repositories.html" ctx)))

(defn repositories-shell
  [{ws :workflow-store {component-id :component_id} :params}]
  (let [component (components/get-component ws component-id)
        solution (when component (solutions/get-solution ws (:solution_id component)))
        domain (when solution (domains/get-domain ws (:domain_id solution)))
        org (when domain (organizations/get-organization ws (:org_id domain)))
        component-view (when component
                         {:component_id (:component_id component)
                          :name (:name component)
                          :description (:description component)
                          :state (humanize-state (:state component))
                          :created_at (when-let [ts (:created_at component)]
                                        (.format (java.text.SimpleDateFormat. "yyyy-MM-dd") ts))})
        crumbs (->> (make-crumbs ["Organizations" "/ui/organizations"]
                                 [(:name org) (when org (str "/ui/organizations/" (:org_id domain)))]
                                 [(:name domain) (when domain (str "/ui/domains/" (:domain_id domain)))]
                                 [(:name solution) (when solution (str "/ui/solutions/" (:solution_id solution) "/components"))]
                                 [(:name component) nil])
                    (remove (fn [crumb] (nil? (:label crumb)))))]
    (render "repositories.html"
            {:component_id component-id
             :component component-view
             :breadcrumbs crumbs})))

(defn repositories-fragment
  [{ws :workflow-store {component-id :component_id} :params {l "limit" o "offset"} :query-params}]
  (-> (render-repositories-fragment ws component-id
                                   {:limit  (parse-int l PAGE-SIZE)
                                    :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn new-repository-fragment
  [{ws :workflow-store {component-id :component_id} :params}]
  (-> (render "fragments/repository_new.html"
              {:csrf csrf/*anti-forgery-token*
               :component_id component-id})
      resp/response
      (resp/content-type "text/html")))

(defn create-repository-fragment!
  [{{:strs [component-id git-url default-branch description]} :form-params
    ws :workflow-store}]
  (try
    (let [repository-input {:component-id component-id
                            :git-url git-url
                            :default-branch default-branch
                            :description description
                            :meta {}}
          _ (repositories/create-repository ws repository-input)]
      (-> (render-repositories-fragment ws component-id {:limit 10 :offset 0})
          resp/response
          (resp/content-type "text/html")))
    (catch Exception e
      (log/error "Failed to create repository:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error creating repository:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

;; ------------------------------------------------------------
;;  Admin: LLM models
;; ------------------------------------------------------------

(defn render-llm-models-fragment [cs {:keys [limit offset]}]
  (let [limit   (or limit PAGE-SIZE)
        offset  (or offset 0)
        rows    (map db-model->ui-row
                     (llm-models/list-models cs {:limit limit :offset offset}))
        ctx     {:rows        rows
                 :limit       limit
                 :offset      offset
                 :prev-offset (max 0 (- offset limit))
                 :next-offset (+ offset limit)
                 :prev?       (pos? offset)
                 :next?       (= limit (count rows))
                 :page-num    (inc (quot offset limit))}]
    (render "fragments/admin_llm_models.html" ctx)))

(defn llm-models-shell [_]
  (render "admin_llm_models.html"
          {:breadcrumbs (make-crumbs ["Admin" "/ui/admin/llm-models"]
                                     ["LLM Management" nil])}))

(defn llm-models-fragment
  [{cs :conversation-store {l "limit" o "offset"} :query-params}]
  (-> (render-llm-models-fragment cs
                                  {:limit  (parse-int l PAGE-SIZE)
                                   :offset (parse-int o 0)})
      resp/response
      (resp/content-type "text/html")))

(defn render-llm-model-detail [cs model-id]
  (if-let [model (llm-models/get-model cs model-id)]
    (let [pricing (llm-models/list-model-pricing cs model-id)
          ctx {:model (model->form model)
               :pricing_rows (map db-pricing->ui-row pricing)
               :csrf csrf/*anti-forgery-token*}]
      (render "fragments/admin_llm_model_detail.html" ctx))
    nil))

(defn llm-model-detail-fragment
  [{cs :conversation-store {model-id :model-id} :params}]
  (if-let [html (render-llm-model-detail cs model-id)]
    (-> html resp/response (resp/content-type "text/html"))
    (-> (resp/response "Model not found") (resp/status 404))))

(defn update-llm-model-fragment!
  [{{:strs [status context-window-tokens max-output-tokens
            supports-tools supports-vision supports-json-schema
            default-temperature default-top-p]} :form-params
    cs :conversation-store
    {model-id :model-id} :params}]
  (try
    (let [updates {:status status
                   :context_window_tokens (parse-int-or-nil context-window-tokens)
                   :max_output_tokens (parse-int-or-nil max-output-tokens)
                   :supports_tools (boolean supports-tools)
                   :supports_vision (boolean supports-vision)
                   :supports_json_schema (boolean supports-json-schema)
                   :default_temperature (parse-decimal default-temperature)
                   :default_top_p (parse-decimal default-top-p)}]
      (llm-models/update-model! cs model-id updates)
      (-> (render-llm-model-detail cs model-id)
          resp/response
          (resp/content-type "text/html")))
    (catch Exception e
      (log/error "Failed to update model:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error updating model:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

(defn create-model-pricing-fragment!
  [{{:strs [currency input-per-1m-tokens output-per-1m-tokens
            cached-input-per-1m-tokens cache-write-per-1m-tokens
            effective-from effective-to notes]} :form-params
    cs :conversation-store
    {model-id :model-id} :params}]
  (try
    (let [pricing-input {:model_id model-id
                         :currency currency
                         :input_per_1m_tokens (parse-decimal input-per-1m-tokens)
                         :output_per_1m_tokens (parse-decimal output-per-1m-tokens)
                         :cached_input_per_1m_tokens (parse-decimal cached-input-per-1m-tokens)
                         :cache_write_per_1m_tokens (parse-decimal cache-write-per-1m-tokens)
                         :effective_from (parse-datetime-local effective-from)
                         :effective_to (parse-datetime-local effective-to)
                         :notes notes
                         :meta {}}]
      (llm-models/create-model-pricing! cs pricing-input)
      (-> (render-llm-model-detail cs model-id)
          resp/response
          (resp/content-type "text/html")))
    (catch Exception e
      (log/error "Failed to create model pricing:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error adding pricing:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

(defn model-pricing-editor-placeholder
  [{:keys [params]}]
  (-> (render "fragments/admin_llm_pricing_placeholder.html" params)
      resp/response
      (resp/content-type "text/html")))

(defn model-pricing-edit-fragment
  [{cs :conversation-store {model-id :model-id pricing-id :pricing-id} :params}]
  (if-let [pricing-id (parse-long pricing-id)]
    (if-let [pricing (llm-models/get-model-pricing cs pricing-id)]
      (if (= (str (:model_id pricing)) model-id)
        (-> (render "fragments/admin_llm_pricing_edit.html"
                    {:pricing (pricing->form pricing)
                     :csrf csrf/*anti-forgery-token*})
            resp/response
            (resp/content-type "text/html"))
        (-> (resp/response "Pricing entry does not belong to model")
            (resp/status 400)))
      (-> (resp/response "Pricing entry not found")
          (resp/status 404)))
    (-> (resp/response "Invalid pricing entry")
        (resp/status 400))))

(defn update-model-pricing-fragment!
  [{{:strs [currency input-per-1m-tokens output-per-1m-tokens
            cached-input-per-1m-tokens cache-write-per-1m-tokens
            effective-from effective-to notes]} :form-params
    cs :conversation-store
    {model-id :model-id pricing-id :pricing-id} :params}]
  (try
    (if-let [pricing-id (parse-long pricing-id)]
      (let [updates {:currency currency
                     :input_per_1m_tokens (parse-decimal input-per-1m-tokens)
                     :output_per_1m_tokens (parse-decimal output-per-1m-tokens)
                     :cached_input_per_1m_tokens (parse-decimal cached-input-per-1m-tokens)
                     :cache_write_per_1m_tokens (parse-decimal cache-write-per-1m-tokens)
                     :effective_from (parse-datetime-local effective-from)
                     :effective_to (parse-datetime-local effective-to)
                     :notes notes
                     :meta {}}]
        (llm-models/update-model-pricing! cs pricing-id updates)
        (-> (render-llm-model-detail cs model-id)
            resp/response
            (resp/content-type "text/html")))
      (-> (resp/response "Invalid pricing entry")
          (resp/status 400)))
    (catch Exception e
      (log/error "Failed to update model pricing:" (.getMessage e))
      (-> (str "<div class='bg-red-100 border border-red-400 text-red-700 px-4 py-3 rounded'>"
               "<strong>Error updating pricing:</strong> " (.getMessage e)
               "</div>")
          resp/response
          (resp/status 200)))))

;; ------------------------------------------------------------
;;  SSE handler
;; ------------------------------------------------------------

(defn sse-handler
  "Server-sent events handler for streaming HTML fragments to clients"
  [{:keys [params] :as req}]
  (let [client-id (get params :client-id)]
    (log/info "SSE connection attempt for client:" client-id)
    (httpkit/with-channel req channel
      (httpkit/on-close channel (fn [status]
                                  (log/info "SSE channel closed for client:" client-id "status:" status)
                                  (swap! sse-connections dissoc client-id)))
      (httpkit/send! channel {:status 200
                              :headers {"Content-Type" "text/event-stream"
                                        "Cache-Control" "no-cache"
                                        "Connection" "keep-alive"
                                        "Access-Control-Allow-Origin" "*"
                                        "Access-Control-Allow-Credentials" "true"}})
      (log/info "SSE channel opened for client:" client-id)
      (swap! sse-connections assoc client-id channel)
      (httpkit/send! channel "data: connected\n\n")
      (log/info "SSE initial message sent to client:" client-id)
      ;; Keep the connection alive - don't return anything that would close it
      nil)))

(defn poll-messages
  "Polling endpoint to retrieve queued messages for a client"
  [{:keys [params] :as req}]
  (let [client-id (get params :client-id)
        messages (get @message-queue client-id [])]
    (if (seq messages)
      (do
        (log/info "Delivering" (count messages) "queued messages to client:" client-id)
        ;; Clear the messages for this client
        (swap! message-queue dissoc client-id)
        ;; Return all messages concatenated
        (-> (apply str messages)
            resp/response
            (resp/content-type "text/html")))
      ;; Return empty response when no messages
      (-> ""
          resp/response
          (resp/content-type "text/html")))))

;; ------------------------------------------------------------
;;  ROUTE TABLE (thin wrappers)
;; ------------------------------------------------------------

(defroutes ui-routes
           (context "/ui" []
             ;; full pages
             (GET  "/"              [] home-page)
             (GET  "/projects"      [] projects-shell)
             (GET  "/projects/new"  [] new-project-page)
             (GET  "/organizations" [] organizations-shell)
             (GET  "/organizations/new" [] new-organization-page)
             (GET  "/organizations/:org-id" [] organization-detail)
             (GET  "/domains"       [] domains-shell)
             (GET  "/domains/:domain_id" [] domain-detail-shell)
             (GET  "/help"          [] help-page)
             (GET  "/about"         [] about-page)
             (GET  "/admin/llm-models" [] llm-models-shell)

             ;; project fragments & CRUD
             (GET    "/fragments/projects" [] projects-fragment)
             (GET    "/projects/:project-id" [] project-shell)
             (DELETE "/projects/:project-id" [] delete-project!)

             ;; organization fragments & CRUD
             (GET "/fragments/organizations" [] organizations-fragment)
             (POST "/organizations" [] create-organization!)
             (GET "/fragments/organizations/:org-id/domains" [] organization-domains-fragment)
             (GET "/fragments/organizations/:org-id/domains/new" [] new-domain-for-org-fragment)
             (POST "/fragments/organizations/:org-id/domains" [] create-domain-for-org!)

             ;; domain fragments
             (GET "/fragments/domains" [] domains-fragment)
             (GET "/fragments/domains/new" [] new-domain-fragment)
             (POST "/fragments/domains" [] create-domain-fragment!)
             (POST "/domains" [] create-domain!)

             ;; solution pages & fragments
             (GET "/domains/:domain_id/solutions" [] domain-detail-shell)
             (GET "/fragments/domains/:domain_id/solutions-tab" [] domain-solutions-tab)
             (GET "/fragments/domains/:domain_id/solutions" [] solutions-fragment)
             (GET "/fragments/domains/:domain_id/solutions/new" [] new-solution-fragment)
             (POST "/fragments/solutions" [] create-solution-fragment!)
             (GET "/fragments/domains/:domain_id/sessions-tab" [] domain-sessions-tab)
             (GET "/fragments/domains/:domain_id/sessions" [] domain-sessions-fragment)
             (GET "/fragments/domains/:domain_id/sessions/new" [] domain-new-session-fragment)
             (POST "/fragments/domains/:domain_id/sessions" [] create-domain-session!)

             ;; component pages & fragments
             (GET "/solutions/:solution_id/components" [] components-shell)
             (GET "/fragments/solutions/:solution_id/components" [] components-fragment)
             (GET "/fragments/solutions/:solution_id/components/new" [] new-component-fragment)
             (POST "/fragments/components" [] create-component-fragment!)

             ;; repository pages & fragments
             (GET "/components/:component_id/repositories" [] repositories-shell)
             (GET "/fragments/components/:component_id/repositories" [] repositories-fragment)
             (GET "/fragments/components/repositories/options" [] repository-options-fragment)
             (GET "/fragments/components/:component_id/repositories/new" [] new-repository-fragment)
             (POST "/fragments/repositories" [] create-repository-fragment!)

             ;; admin: LLM models
             (GET  "/fragments/admin/llm-models" [] llm-models-fragment)
             (GET  "/fragments/admin/llm-models/:model-id" [] llm-model-detail-fragment)
             (POST "/fragments/admin/llm-models/:model-id" [] update-llm-model-fragment!)
             (POST "/fragments/admin/llm-models/:model-id/pricing" [] create-model-pricing-fragment!)
             (GET  "/fragments/admin/llm-models/:model-id/pricing/placeholder" [] model-pricing-editor-placeholder)
             (GET  "/fragments/admin/llm-models/:model-id/pricing/:pricing-id" [] model-pricing-edit-fragment)
             (POST "/fragments/admin/llm-models/:model-id/pricing/:pricing-id" [] update-model-pricing-fragment!)

             ;; session fragments & actions
             (GET  "/fragments/project/:project-id/session" [] session-fragment)
             (GET  "/poll/:client-id"                       [] poll-messages)
             ;; ✅ NEW: Handle the 'New Session' button
             (POST "/projects/:project-id/sessions"         [] create-session!)

             (GET  "/sessions/:session-id"                  [] session-detail-shell)
             (POST "/sessions/:session-id/messages"         [] append-message!)
             (DELETE "/messages/:message-id"                [] delete-message!)

             ;; tasks
             (GET "/tasks/:task-id"                         [] task-detail)
             (GET "/fragments/project/:project-id/tasks"    [] tasks-fragment)))

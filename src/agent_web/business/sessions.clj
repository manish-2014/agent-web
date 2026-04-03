(ns agent-web.business.sessions
  (:require
    [agent-conversation-dbtier.protocols.conversation :as conversation]
    [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
    [clojure.tools.logging :as log]))

(defn current-user
  "Placeholder user lookup for new chat sessions."
  []
  {:user_id "00000000-0000-0000-0000-000000000001"
   :user_name "Local User"})

(defn list-models
  "List available LLM models from the conversation store."
  [conversation-store]
  (conversation/load-models conversation-store))

(defn list-active-models
  "List available LLM models from the conversation store."
  [conversation-store]
  (conversation/load-active-models conversation-store))

(defn get-model
  "List available LLM models from the conversation store."
  [conversation-store model-id]
  (conversation/get-model-by-id conversation-store model-id))

(defn start-session
  [conversation-store {:keys [domain-id model-id user-id solution-id component-id repo-id]
                       :as session-input}]
  (let [extended? (or component-id repo-id)]
    (when (and extended? (not (and component-id repo-id)))
      (throw (ex-info "start-session requires both :component-id and :repo-id when providing either"
                      {:session-input (select-keys session-input
                                                   [:domain-id :solution-id :component-id :model-id :user-id :repo-id])})))

    (log/info "Creating chat session:"
              {:domain-id    domain-id
               :solution-id  solution-id
               :component-id component-id
               :repo-id      repo-id
               :model-id     model-id
               :user-id      user-id})

    (if extended?
      (conversation/begin-session! conversation-store
                                   domain-id model-id user-id solution-id
                                   component-id repo-id)
      (conversation/begin-session! conversation-store
                                   domain-id model-id user-id solution-id))))


(defn append-message
  "Append a message to a chat session via ConversationStore.

  message-input keys:
    required:
      - :role
      - :content
    optional:
      - :prompt_tokens, :completion_tokens, :created_at, :meta, etc.

  Returns whatever the store returns (often inserted message row/id)."
  [conversation-store session-id {:keys [role] :as message-input}]
  (when-not role
    (throw (ex-info "append-message requires :role"
                    {:session-id session-id
                     :message-input message-input})))

  ;; Use the table-aligned foreign-key name so the web layer and DB layer use
  ;; one canonical field name for persisted chat messages.
  (let [msg-map (assoc message-input :chat_session_id session-id)]
    (log/info "Appending message to session:" session-id "role:" role)
    (conversation/append-message! conversation-store msg-map)))

(defn list-messages
  "List messages for a session via ConversationStore.
   Optional paging map depends on your impl: {:limit N :cursor \"...\"}.

   This is the raw ledger read. Most callers should prefer one of the filtered
   views below (`list-user-visible-messages` or `list-llm-replay-messages`)."
  ([conversation-store session-id]
   (log/info "Listing messages for session:" session-id)
   (conversation/load-chat-messages conversation-store session-id))
  ([conversation-store session-id paging]
   (log/info "Listing messages for session:" session-id "paging:" (pr-str paging))
   (conversation/load-chat-messages conversation-store session-id paging)))

(defn list-user-visible-messages
  "Return only the rows that should be rendered in the chat UI.

   This hides internal tool, summary, request, response, and failure rows."
  [conversation-store session-id]
  (log/info "Listing user-visible messages for session:" session-id)
  (conversation/load-user-visible-messages conversation-store session-id))

(defn list-llm-replay-messages
  "Return the normalized transcript that should be sent back into the LLM on
   the next multi-turn call.

   This includes tool messages and injected memory/system rows, because those
   affect what the model should see after a restart."
  [conversation-store session-id]
  (log/info "Listing replay messages for session:" session-id)
  (conversation/load-llm-replay-messages conversation-store session-id))

(defn record-conversation-event
  "Persist one normalized framework event into the conversation ledger.

   The web layer uses this from the framework `on-event` callback so the DB is
   the durable record of the conversation, not just the final assistant text."
  [conversation-store session-id event]
  (log/debug "Recording conversation event" {:session-id session-id
                                             :event/type (:event/type event)
                                             :run/id (:run/id event)
                                             :event/seq (:event/seq event)})
  (conversation/record-conversation-event! conversation-store session-id event))

(defn delete-message
  "Delete a message from a session.
   Note: This function assumes your ConversationStore implementation has a delete-message! method."
  [conversation-store message-id]
  "later")

(defn get-session
  [conversation-store session-id]
  (conversation/load-session conversation-store session-id))

(defn load-session-chat-details
  [conversation-store session-id]
  (conversation/load-session-chat-details conversation-store session-id))

(defn list-sessions
  ([conversation-store domain-id]
   (log/info "Listing sessions for domain ID:" domain-id)
   (conversation/load-sessions conversation-store domain-id))
  ([conversation-store domain-id paging]
   ;; fix log message (was "project ID")
   (log/info "Listing sessions for domain ID:" domain-id "paging:" (pr-str paging))
   (conversation/load-sessions conversation-store domain-id paging)))

(defn list-sessions-for-solution
  [conversation-store domain-id solution-id]
  (log/info "Listing sessions for domain ID:" domain-id "solution ID:" solution-id)
  (conversation/load-sessions-for-solution conversation-store domain-id solution-id))

(defn finalize-session
  "Finalize a chat session if the dbtier supports it.
  Currently a no-op to keep the API compatible."
  [conversation-store session-id]
  (log/info "Finalize session requested for session ID:" session-id)
  nil)

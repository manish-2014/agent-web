(ns agent-web.business.llm-controller
  (:require
    [clojure.tools.logging :as log]
    [clojure.java.io :as io]
    [agent-web.business.solutions :as solutions]
    [agent-web.business.sessions :as chat]
    [agent-conversation-dbtier.core :as dbtier]
    [gen-ai-agent.summariser.llm :as llm-summariser]
    [gen-ai-agent.core :as ai]
    [gen-ai-agent.config-loader :as ai-config-loader]))

(defonce ai-config*
  ;; Delay config loading so uberjar compile doesn't require config.yaml.
  (delay (ai-config-loader/load-config)))

(defn load-base-system-prompt
  "Load the base system prompt from resources/prompts/."
  []
  (if-let [url (io/resource "prompts/sr-developers-system-prompt.txt")]
    (slurp url)
    (do
      (log/warn "Base system prompt not found at resources/prompts/sr-developers-system-prompt.txt")
      "")))

(defn load-summarisation-prompt
  "Load summarisation prompt from resources/prompts/.
   Falls back to framework default when not found."
  []
  (if-let [url (io/resource "prompts/sr-developers-summarisation-prompt.txt")]
    (slurp url)
    (do
      (log/warn "Summarisation prompt not found at resources/prompts/sr-developers-summarisation-prompt.txt; using framework default.")
      llm-summariser/default-prompt)))

(def summarization-model  {:provider :deepseek
                           :model_name "deepseek-chat"
                           :max_tokens 81992
                           })

(def ^:private session-todo-tool-names
  #{"create-todo"
    "update-todo"
    "get-todo"
    "list-todos"
    "list-todos-by-status"
    "set-todo-status"
    "set-todo-order"
    "delete-todo"})

(defn- inject-chat-session-id
  [chat-id tool-name args]
  (let [args* (if (map? args) args {})
        chat-id* (str chat-id)]
    (if (contains? session-todo-tool-names tool-name)
      (-> args*
          (assoc :chatSessionId chat-id*)
          (assoc "chatSessionId" chat-id*))
      args*)))

(defn- persist-chat-message!
  [conversation-store chat-id msg]
  ;; Use one short DB transaction per durable write. We do not keep one long
  ;; transaction open across the whole LLM call, because the model/tool run may
  ;; take a long time and we only need atomicity for each individual ledger row.
  (dbtier/with-conversation-tx conversation-store
    (fn [store-tx]
      (chat/append-message store-tx chat-id msg))))

(defn- persist-conversation-event!
  [conversation-store chat-id event]
  ;; Each `on-event` callback becomes one append-only row in the conversation
  ;; ledger. The DB tier is responsible for idempotency on `(run/id, event/seq)`.
  (dbtier/with-conversation-tx conversation-store
    (fn [store-tx]
      (chat/record-conversation-event store-tx chat-id event))))

(defn- remember-first-failure!
  [failure* t]
  (compare-and-set! failure* nil t)
  t)

(defn- event-recorder
  [conversation-store chat-id failure*]
  ;; The framework will call this function many times during one multi-turn run.
  ;; If one event cannot be persisted, we remember that first failure and
  ;; rethrow so the outer request can fail rather than pretending the run was
  ;; durably stored when it was not.
  (fn [event]
    (try
      (persist-conversation-event! conversation-store chat-id event)
      (catch Throwable t
        (remember-first-failure! failure* t)
        (throw t)))))

(defn- throw-persistence-failure!
  [chat-id persistence-error llm-error]
  ;; Surface persistence failure as the primary error. If both the LLM call and
  ;; the event write failed, the original LLM error message is still attached in
  ;; ex-data for debugging.
  (throw (ex-info "Conversation persistence failed while processing the LLM run."
                  {:chat-id chat-id
                   :persistence-error (.getMessage ^Throwable persistence-error)
                   :llm-error (some-> llm-error .getMessage)}
                  persistence-error)))

(defn gen-ai-response
  [conversation-store chat-id user-id user-message]
  (let [session (chat/load-session-chat-details  conversation-store chat-id)
        _ (log/info "found chat-session for id" chat-id "session:" session)

        ;; Build addendum (empty strings instead of nil)
        solution-context  (if-let [sn (:solution_name  session)]
                            (str "The conversation is about Solution id: " sn ". ")
                            "")
        component-context (if-let [cn (:component_name session)]
                            (str "Component id: " cn ". ")
                            "")

        system-prompt-addendum (str solution-context component-context)

        ;; Base sys prompt from config + addendum
        base-sys-prompt (load-base-system-prompt)
        sys-prompt (str base-sys-prompt
                        (when (seq system-prompt-addendum)
                          (str "\n\nContext:\n" system-prompt-addendum)))

        ;; Extract only the model fields the framework needs. The full session
        ;; row contains lots of UI/database detail that the LLM setup does not
        ;; care about.
        model (select-keys session [:model_id
                                    :provider
                                    :model_name
                                    :status
                                    :supports_tools
                                    :context_window_tokens
                                    :max_output_tokens
                                    :default_temperature
                                    :default_top_p])
        ;; Load the replay transcript before appending the new user turn.
        ;; `multi-turn-talk` will add `:new-prompt` itself, so the DB write and
        ;; the LLM request stay in sync without duplicating the latest user row.
        ai-messages (chat/list-llm-replay-messages conversation-store chat-id)

        ;; Persist the user row before the expensive model setup so the ledger
        ;; still has the prompt if the request fails early.
        _ (persist-chat-message! conversation-store chat-id
                                 {:role "user" :content user-message :user_id user-id})

        ;; Per-user/provider ctx
        ctx (ai/agent-setup model (force ai-config*))
        dispatch (or (get-in ctx [:mcp :dispatch]) (ai/mcp-dispatch))
        ;; The MCP router is wrapped so session-scoped todo tools automatically
        ;; receive the current chat id in their arguments.
        decorated-router (ai/mcp-router
                           dispatch
                           {:decorate-tool-call-fn
                            (fn [tool-name args]
                              (inject-chat-session-id chat-id tool-name args))})
        ctx* (assoc ctx :router decorated-router)
        _ (log/info "LLM Context prepared for model" (:model_name session))
        _ (log/info (pr-str ctx))

        sum-cfg summarization-model
        sum-ctx (ai/agent-setup (:provider sum-cfg) (:model_name sum-cfg) (force ai-config*))
        _ (llm-summariser/set-summariser-prompt! (load-summarisation-prompt))
        _ (log/info "Summarization Context prepared for model" (:model_name sum-cfg))
        _ (log/info (pr-str sum-ctx))
        _ (log/info "--------- Creating summariser ---------")
        summariser (llm-summariser/->LlmSummariser (:agent sum-ctx) (:model_name sum-cfg))

        topic (str "chat-id=" chat-id
                   " solution_id=" (:solution_id session)
                   " user_id=" (:user_id session))
        _ (log/info "topic:" topic)
        persistence-error* (atom nil)
        on-event (event-recorder conversation-store chat-id persistence-error*)

        ;; Call into the framework with:
        ;; 1. replay transcript from the DB
        ;; 2. the new user prompt
        ;; 3. a callback that durably records every intermediate event
        assistant-messages
        (try
          (let [result (ai/multi-turn-talk ctx* sys-prompt
                                           {:topic topic
                                            :messages ai-messages
                                            :new-prompt user-message
                                            :opts (merge (:model-opts ctx)
                                                         {:force-memo-tokens (int (* 0.8 (or (:context_window_tokens session) 64436)))
                                                          :summariser summariser})
                                            :on-event on-event})]
            (when-let [persistence-error @persistence-error*]
              (throw-persistence-failure! chat-id persistence-error nil))
            result)
          (catch Throwable t
            (if-let [persistence-error @persistence-error*]
              (throw-persistence-failure! chat-id persistence-error t)
              (throw t))))

        ;; Providers may return either `{:messages [...]}` or just the vector.
        ;; Normalize that here so the rest of the controller can stay simple.
        final-messages (if (map? assistant-messages)
                         (:messages assistant-messages)
                         assistant-messages)

        ai-response (-> final-messages last :content)]

    (log/info "AI Response:" ai-response)
    ai-response))

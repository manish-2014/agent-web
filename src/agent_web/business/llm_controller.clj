(ns agent-web.business.llm-controller
  (:require
    [clojure.tools.logging :as log]
    [clojure.java.io :as io]
    [agent-web.business.solutions :as solutions]
    [agent-web.business.sessions :as chat]
    [gen-ai-agent.summariser.llm :as llm-summariser]
    [gen-ai-agent.core :as ai]
    [gen-ai-agent.config-loader :as ai-config-loader]))

(defonce ai-config (ai-config-loader/load-config))

(defn load-base-system-prompt
  "Load the base system prompt from resources/prompts/."
  []
  (if-let [url (io/resource "prompts/sr-developers-system-prompt.txt")]
    (slurp url)
    (do
      (log/warn "Base system prompt not found at resources/prompts/sr-developers-system-prompt.txt")
      "")))

(def summarization-model  {:provider :deepseek
                           :model_name "deepseek-chat"
                           :max_tokens 81992
                           })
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

        model (select-keys session [:provider :model_name :context_window_tokens :max_output_tokens])
        ; _ (log/info "using model" model)

        ;; Per-user/provider ctx
        ctx (ai/agent-setup model ai-config)
        _ (log/info "LLM Context prepared for model" (:model_name session))
        _ (log/info (pr-str ctx))

        sum-cfg summarization-model
        sum-ctx (ai/agent-setup (:provider sum-cfg) (:model_name sum-cfg) ai-config)
        _ (log/info "Summarization Context prepared for model" (:model_name sum-cfg))
        _ (log/info (pr-str sum-ctx))
        _ (log/info "--------- Creating summariser ---------")
        summariser (llm-summariser/->LlmSummariser (:agent sum-ctx) (:model_name sum-cfg))


        ;; Messages from DB (do NOT inject system here; multi-turn-talk will ensure it)
        messages (chat/list-messages conversation-store chat-id)
        ai-messages (mapv #(select-keys % [:role :content]) messages)

        ;; Persist the user message first (optional, but consistent)
        _ (chat/append-message conversation-store chat-id
                               {:role "user" :content user-message :user_id user-id})

        topic (str "chat-id=" chat-id
                   " solution_id=" (:solution_id session)
                   " user_id=" (:user_id session))
        _ (log/info "topic:" topic)

        ;; Call LLM correctly: ctx + sys-prompt + request map
        assistant-messages
        (ai/multi-turn-talk ctx sys-prompt
                            {:topic topic
                             :messages ai-messages
                             :new-prompt user-message
                             :opts (merge (:model-opts ctx) {
                                                             :force-memo-tokens (int (* 0.8 (or (:context_window_tokens session) 64436)))

                                                             :summariser summariser

                                                             })})

        ;; Your providers return {:messages [...] ...} in most implementations.
        ;; If your multi-turn-talk returns just the vector, adjust accordingly.
        final-messages (if (map? assistant-messages)
                         (:messages assistant-messages)
                         assistant-messages)

        ai-response (-> final-messages last :content)]

    (log/info "AI Response:" ai-response)

    ;; Persist assistant response
    (chat/append-message conversation-store chat-id
                         {:role "assistant"
                          :content ai-response
                          :token-in 100
                          :token-out 2000})

    ai-response))

(ns agent-web.business.llm-models
  (:require
    [agent-conversation-dbtier.protocols.conversation :as conversation]
    [clojure.tools.logging :as log]
    [next.jdbc :as jdbc]
    [next.jdbc.result-set :as rs]))

(defn- datasource [conversation-store]
  (or (:datasource conversation-store)
      (:ds conversation-store)))

(defn list-models
  "List all LLM models with optional pagination."
  ([conversation-store]
   (list-models conversation-store {}))
  ([conversation-store {:keys [limit offset] :or {limit 50 offset 0}}]
   (if-let [ds (datasource conversation-store)]
     (jdbc/execute! ds
                    ["SELECT * FROM llm_models
                      ORDER BY model_family, model_name, model_version
                      LIMIT ? OFFSET ?"
                     (long limit)
                     (long offset)]
                    {:builder-fn rs/as-unqualified-lower-maps})
     (do
       (log/warn "No datasource available on conversation-store; returning empty model list.")
       []))))

(defn get-model
  "Load a single model by ID."
  [conversation-store model-id]
  (conversation/get-model-by-id conversation-store model-id))

(defn update-model!
  "Update an existing LLM model by ID."
  [conversation-store model-id updates]
  (conversation/update-model! conversation-store model-id updates))

(defn list-model-pricing
  "List pricing entries for a model."
  [conversation-store model-id]
  (conversation/load-model-pricing conversation-store model-id))

(defn get-model-pricing
  "Load a single pricing entry by ID."
  [conversation-store pricing-id]
  (conversation/get-model-pricing conversation-store pricing-id))

(defn create-model-pricing!
  "Create a pricing entry for a model."
  [conversation-store pricing-input]
  (conversation/create-model-pricing! conversation-store pricing-input))

(defn update-model-pricing!
  "Update a pricing entry by ID."
  [conversation-store pricing-id updates]
  (conversation/update-model-pricing! conversation-store pricing-id updates))

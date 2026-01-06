(ns agent-web.business.components
  "Business layer for component operations - bridges UI handlers to workflow store"
  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
            [clojure.tools.logging :as log]
            [next.jdbc :as jdbc]
            [next.jdbc.result-set :as rs])
  (:import (java.util UUID)))

(defn- ensure-uuid [v]
  (cond
    (nil? v) (throw (ex-info "UUID parameter was nil!" {}))
    (instance? UUID v) v
    (string? v) (UUID/fromString v)
    :else (throw (ex-info (str "Cannot coerce to UUID: " (type v)) {:value v}))))

(defn- datasource [workflow-store]
  (or (:datasource workflow-store)
      (:ds workflow-store)))

(defn create-component
  "Create a new component"
  [workflow-store component-input]
  (log/info "Creating component with input:" (pr-str component-input))
  (workflow/create-component! workflow-store component-input))

(defn list-components
  "List components with optional pagination"
  ([workflow-store solution-id]
   (let [components (workflow/list-components workflow-store solution-id)]
     (log/info "Listing components for solution" solution-id ":" (count components))
     components))
  ([workflow-store solution-id paging]
   (let [components (workflow/list-components workflow-store solution-id paging)]
     (log/info "Listing paginated components for solution" solution-id ":" (count components))
     components)))

(defn get-component
  "Load a single component by ID."
  [workflow-store component-id]
  (if-let [ds (datasource workflow-store)]
    (jdbc/execute-one! ds
                       ["SELECT * FROM components WHERE component_id=?"
                        (ensure-uuid component-id)]
                       {:builder-fn rs/as-unqualified-lower-maps})
    (do
      (log/warn "No datasource available on workflow-store; cannot load component.")
      nil)))

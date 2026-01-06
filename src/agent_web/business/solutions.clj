(ns agent-web.business.solutions
  "Business layer for solution operations - bridges UI handlers to workflow store"
  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
            [clojure.tools.logging :as log]))

(defn create-solution
  "Create a new solution"
  [workflow-store solution-input]
  (log/info "Creating solution with input:" (pr-str solution-input))
  (workflow/create-solution! workflow-store solution-input))

(defn list-solutions
  "List solutions with optional pagination"
  ([workflow-store domain-id]
   (let [solutions (workflow/list-solutions workflow-store domain-id)]
     (log/info "Listing solutions for domain" domain-id ":" (count solutions))
     solutions))
  ([workflow-store domain-id paging]
   (let [solutions (workflow/list-solutions workflow-store domain-id paging)]
     (log/info "Listing paginated solutions for domain" domain-id ":" (count solutions))
     solutions)))

(defn get-solution
  "Get a single solution by ID"
  [workflow-store solution-id]
  (log/info "Getting solution by ID:" solution-id)
  (workflow/get-solution workflow-store solution-id))


(defn get-solution
  "Get a single solution by ID"
  [workflow-store solution-id]
  (log/info "Getting solution by ID:" solution-id)
  (workflow/get-solution workflow-store solution-id))


(defn get-component
  "Get a single solution by ID"
  [workflow-store component-id]
  (log/info "Getting component by ID:" component-id)
  (workflow/get-component workflow-store component-id))

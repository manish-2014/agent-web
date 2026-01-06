(ns agent-web.business.domains
  "Business layer for domain operations - bridges UI handlers to workflow store"
  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
            [clojure.tools.logging :as log]))

(defn create-domain
  "Create a new domain"
  [workflow-store domain-input]
  (log/info "Creating domain with input:" (pr-str domain-input))
  (workflow/create-domain! workflow-store domain-input))

(defn list-domains
  "List domains with optional pagination"
  ([workflow-store]
   (let [domains (workflow/list-domains workflow-store)]
     (log/info "Listing domains:" (count domains))
     domains))
  ([workflow-store paging]
   (let [domains (workflow/list-domains workflow-store paging)]
     (log/info "Listing paginated domains:" (count domains))
     domains)))

(defn get-domain
  "Get a single domain by ID"
  [workflow-store domain-id]
  (log/info "Getting domain by ID:" domain-id)
  (workflow/get-domain workflow-store domain-id))

(defn update-domain
  "Update an existing domain"
  [workflow-store domain-id updates]
  (log/info "Updating domain" domain-id "with updates:" (pr-str updates))
  (workflow/update-domain! workflow-store domain-id updates))

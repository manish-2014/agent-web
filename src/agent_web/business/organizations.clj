(ns agent-web.business.organizations
  "Business layer for organization operations - bridges UI handlers to workflow store"
  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
            [clojure.tools.logging :as log]))

(defn create-organization
  "Create a new organization"
  [workflow-store org-input]
  (log/info "Creating organization with input:" (pr-str org-input))
  (workflow/create-organization! workflow-store org-input))

(defn list-organizations
  "List organizations with optional pagination"
  ([workflow-store]
   (let [orgs (workflow/list-organizations workflow-store)]
     (log/info "Listing organizations:" (count orgs))
     orgs))
  ([workflow-store paging]
   (let [orgs (workflow/list-organizations workflow-store paging)]
     (log/info "Listing paginated organizations:" (count orgs))
     orgs)))

(defn get-organization
  "Get a single organization by ID"
  [workflow-store org-id]
  (log/info "Getting organization by ID:" org-id)
  (workflow/get-organization workflow-store org-id))

(defn update-organization
  "Update an existing organization"
  [workflow-store org-id updates]
  (log/info "Updating organization" org-id "with updates:" (pr-str updates))
  (workflow/update-organization! workflow-store org-id updates))

(defn list-domains-by-org
  "List domains for an organization with optional pagination"
  ([workflow-store org-id]
   (let [domains (workflow/list-domains-by-org workflow-store org-id)]
     (log/info "Listing domains for org" org-id ":" (count domains))
     domains))
  ([workflow-store org-id paging]
   (let [domains (workflow/list-domains-by-org workflow-store org-id paging)]
     (log/info "Listing paginated domains for org" org-id ":" (count domains))
     domains)))

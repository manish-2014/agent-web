(ns agent-web.business.repositories
  "Business layer for repository operations - bridges UI handlers to workflow store"
  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
            [clojure.tools.logging :as log]))

(defn create-repository
  "Create a new repository"
  [workflow-store repository-input]
  (log/info "Creating repository with input:" (pr-str repository-input))
  (workflow/create-repository! workflow-store repository-input))

(defn list-repositories
  "List repositories with optional pagination"
  ([workflow-store component-id]
   (let [repositories (workflow/list-repositories workflow-store component-id)]
     (log/info "Listing repositories for component" component-id ":" (count repositories))
     repositories))
  ([workflow-store component-id paging]
   (let [repositories (workflow/list-repositories workflow-store component-id paging)]
     (log/info "Listing paginated repositories for component" component-id ":" (count repositories))
     repositories)))

(defn get-repository
  "Get a single repository by ID"
  [workflow-store repo-id]
  (log/info "Getting repository by ID:" repo-id)
  (workflow/get-repository workflow-store repo-id))

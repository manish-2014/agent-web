(ns agent-web.business.projects

  (:require [agent-conversation-dbtier.protocols.agent-workflow :as workflow]
    ; add logging or other necessary requires here
            [clojure.tools.logging :as log]
            )

  )

(defn create-project
  [workflow-store project-input]

  (workflow/create-project! workflow-store project-input))

(defn list-projects
  ([workflow-store]
  (let [projects (workflow/list-projects workflow-store)]
    (log/info "Listing projects:" (count projects) ", first: " (-> projects first pr-str))
    ;(log/info "loaded projects:" (map pr-str projects) )
    projects
    ))
  ([workflow-store  paging]
   (let [projects (workflow/list-projects workflow-store  paging)]
     (log/info "Listing paginated projects:" (count projects) ", first: " (-> projects first pr-str))
     ;(log/info "loaded projects:" (map pr-str projects) )
     projects
     ))

  )



(defn get-project
  [workflow-store project-id]
  (workflow/get-project workflow-store project-id))

(defn update-project-state
  [workflow-store project-id state]
  (workflow/set-project-state! workflow-store project-id state))

(defn submit-project
  "Submit a project to the workflow pipeline if supported.
  Currently a no-op to keep the API compatible."
  [workflow-store project-id]
  (log/info "Submit project requested for ID:" project-id)
  nil)




(defn delete-project [workflow-store project-id]
  (log/info "Deleting project with ID:" project-id)
  (workflow/delete-project! workflow-store ( java.util.UUID/fromString project-id))
  (let [c (workflow/get-project workflow-store project-id)]
    (if c
      (log/warn "Project still exists after deletion attempt:" (pr-str c))
      (log/info "Project successfully deleted."))
  ))

;;
;; Task helpers are kept in business/ so UI routes don't embed SQL directly.
;;
(ns agent-web.business.tasks
  (:require [clojure.tools.logging :as log]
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

(defn list-tasks
  "Return tasks for a project or by filter.
  Accepts a project-id string/UUID or a filter map like {:task_id ...}."
  ([workflow-store]
   (list-tasks workflow-store {}))
  ([workflow-store filter-or-id]
   (let [{:keys [project_id task_id]}
         (if (map? filter-or-id)
           filter-or-id
           {:project_id filter-or-id})]
     (if-let [ds (datasource workflow-store)]
       (cond
         task_id
         (jdbc/execute! ds
                        ["SELECT * FROM tasks WHERE task_id=?"
                         (ensure-uuid task_id)]
                        {:builder-fn rs/as-unqualified-lower-maps})

         project_id
         (jdbc/execute! ds
                        ["SELECT * FROM tasks WHERE project_id=? ORDER BY created_at DESC"
                         (ensure-uuid project_id)]
                        {:builder-fn rs/as-unqualified-lower-maps})

         :else
         (jdbc/execute! ds
                        ["SELECT * FROM tasks ORDER BY created_at DESC"]
                        {:builder-fn rs/as-unqualified-lower-maps}))
       (do
         (log/warn "No datasource available on workflow-store; returning empty task list.")
         [])))))

(ns agent-web.component
  (:require
    [com.stuartsierra.component :as component]
    [agent-conversation-dbtier.core :as dbtier]
    [agent-web.ws :as ws]))

(defrecord App
  [workflow-store conversation-store ws-server]

  component/Lifecycle
  (start [this]
    ;; Start sub-components, store references
    (let [ws   (component/start (ws/new-ws-server))
          wf   (dbtier/new-workflow-store)
          conv (dbtier/new-conversation-store)]
      (assoc this
        :ws-server         ws
        :workflow-store    wf
        :conversation-store conv)))

  (stop [this]
    ;; Shut the tree down in reverse order
    (when-let [ws (:ws-server this)]
      (component/stop ws))
    ;; Nil-out refs for GC friendliness
    (assoc this
      :ws-server nil
      :workflow-store nil
      :conversation-store nil)))

(defn new-app []
  (map->App {}))

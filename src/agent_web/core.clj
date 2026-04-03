(ns agent-web.core
  (:gen-class)
  (:require [org.httpkit.server :refer [run-server]]
            [agent-web.handler  :refer [app]]))

(defonce stop* (atom nil))

(defn- env-int
  [k default-value]
  (if-let [raw (System/getenv k)]
    (try
      (Integer/parseInt raw)
      (catch Exception _
        default-value))
    default-value))

(defn -main [& _]
  (let [port (env-int "AGENT_WEB_PORT" (env-int "PORT" 8061))
        bind (System/getenv "AGENT_WEB_BIND")]
    (println "▶ Starting http-kit on" (str "http://" (or bind "localhost") ":" port))
    (reset! stop*
            (run-server #'app (cond-> {:port port
                                       :max-body 10485760     ; 10 MB
                                       :worker-name-prefix "http-kit"}
                                (seq bind) (assoc :ip bind))))))

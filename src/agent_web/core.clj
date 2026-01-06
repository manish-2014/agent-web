(ns agent-web.core
  (:gen-class)
  (:require [org.httpkit.server :refer [run-server]]
            [agent-web.handler  :refer [app]]))

(defonce stop* (atom nil))

(defn -main [& _]
  (println "▶ Starting http-kit on http://localhost:8061")
  (reset! stop*
          (run-server #'app {:port 8061
                             :max-body 10485760     ; 10 MB
                             :worker-name-prefix "http-kit"})))

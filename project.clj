(defproject agent-web "0.1.0-SNAPSHOT"
  :description "FIXME: write description"
  :url "http://example.com/FIXME"
  :min-lein-version "2.0.0"
  :dependencies [[org.clojure/clojure "1.10.0"]
                 [compojure "1.6.1"]
                 [ring/ring-defaults "0.6.0"]
                 [ring/ring-json "0.5.1"]
                 [ring/ring-anti-forgery "1.4.0"]
                 [ring/ring-codec "1.3.0"]
                 [agent-conversation-dbtier "0.1.0-SNAPSHOT"]
                 [org.manishsharan/gen-ai-agent "0.1.0-SNAPSHOT"
                  :exclusions [org.slf4j/slf4j-simple]]
                 [com.stuartsierra/component "1.1.0"]
                 [org.apache.logging.log4j/log4j-api "2.23.1"]
                 [org.apache.logging.log4j/log4j-core "2.23.1"]
                 [org.clojure/tools.logging "1.2.4"]
                 [org.apache.logging.log4j/log4j-slf4j2-impl "2.23.1"]
                 [hiccup "1.0.5"]          ;; render HTML as Clojure data
                 [selmer "1.12.59"]        ;; (optional) string-based templating if you prefer
                 [http-kit  "2.9.0-alpha6"]
                 [com.taoensso/sente "1.21.0-beta2"]
                 [com.cognitect/transit-clj "1.0.333"]
                 [cheshire "5.10.0" ]

                 ]
  :plugins [[lein-ring "0.12.5"]]
  ;; ─── Build / run config ──────────────────────────────────
  :main ^:skip-aot agent-web.core      ; ← new entry point
  :uberjar-name "agent-web-standalone.jar"
  :profiles {:uberjar {:aot [agent-web.core]}}

 )

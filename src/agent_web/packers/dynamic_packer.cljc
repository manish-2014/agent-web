(ns agent-web.packers.dynamic-packer

  "A dynamic Sente packer that can dynamically switch
  between edn/transit/binary modes.

  Handy for testing, you wouldn't normally need/want
  something like this in production!

  souce : example-project/src/example/dynamic_packer.cljc
  "
  (:require
    [taoensso.encore :as encore]
    [taoensso.sente  :as sente]
    [taoensso.sente.interfaces :as i]
    [taoensso.sente.packers.transit]))

(defonce mode_ (atom :edn))

(defn- str->bytes [s]
  #?(:clj  (.getBytes ^String s java.nio.charset.StandardCharsets/UTF_8)
     :cljs (.-buffer (.encode (js/TextEncoder.) s))))

(defn- bytes->str [b]
  #?(:clj  (String. ^bytes b java.nio.charset.StandardCharsets/UTF_8)
     :cljs (.decode (js/TextDecoder. "utf-8") (js/Uint8Array. b))))

(comment (-> "foo" str->bytes bytes->str))

(defn get-packer []
  (let [ep sente/edn-packer
        tp (taoensso.sente.packers.transit/get-packer)

        bp ; Simple binary edn packer
        (reify
          i/IPacker2
          (pack   [_ ws? clj    cb-fn] (cb-fn {:value (str->bytes (encore/pr-edn clj))}))
          (unpack [_ ws? packed cb-fn] (cb-fn {:value (encore/read-edn (bytes->str packed))})))

        get-packer
        (fn []
          (case @mode_
            :edn     ep
            :transit tp
            :bin     bp))]

    (reify
      i/IPacker2
      (pack   [_ ws? clj    cb-fn] (i/pack   (get-packer) ws? clj    cb-fn))
      (unpack [_ ws? packed cb-fn] (i/unpack (get-packer) ws? packed cb-fn)))))




#_(future
    (Thread/sleep 1000)
    (log/info "future 1 : append-message!  sending to client" client-id
              "a ping message to test WebSocket connection")
    ;(log/info "future 1  in sync ws-send type is" (type ws-send!) ", value is" (pr-str ws-send!))
    (ws-send! client-id [:server/ping "hello1 from server1"]
              (fn [reply] ; Reply is arbitrary Clojure data
                (log/info "future 1  ws-send-message! reply:" reply)))
    (log/info "future 1  append-message! sent message to client" client-id ))


#_(future
    (Thread/sleep 5000)
    (log/info "future 2 : append-message!  sending to client" client-id
              "a ping message to test WebSocket connection")

    (let [



          row-frag  (str  "<template hx-swap-oob='beforeend:#messages-body'>"
                          (render-row {:role "Assistant"
                                       :content "hello 👋 (from WebSocket)"
                                       :created_at (java.util.Date.)})
                          "</template>")

          ]
      (ws-send! client-id
                [:server/html row-frag]  #_[:server/evt "hello2 hello2"]
                (fn [reply] ; Reply is arbitrary Clojure data
                  (log/info "future 2  ws-send-message! reply:" reply))))
    (log/info "future 2  sent message done to client" client-id ))
# Polling System Design

## Overview
The agent-web application uses HTTP polling to deliver real-time updates to clients. This document describes the current implementation and provides guidance for extending it.

## Architecture

### Core Components

1. **Message Queue** (`message-queue` atom)
   - In-memory storage for pending messages per client
   - Structure: `{client-id [html-fragment1 html-fragment2 ...]}`
   - Cleared when messages are delivered

2. **Polling Endpoint** (`/ui/poll/:client-id`)
   - GET endpoint that returns queued messages for a client
   - Returns empty response (200 OK) when no messages
   - Concatenates all messages and clears queue on delivery

3. **Message Sender** (`send-html-fragment-to-client`)
   - Queues HTML fragments for delivery to specific clients
   - Used by backend processes to push updates

4. **HTMX Frontend**
   - Polls every 2 seconds via `hx-trigger="load, every 2s"`
   - Appends received HTML to `#messages-body`

## Current Implementation

### Backend (routes.clj)

```clojure
;; Message queue storage
(def message-queue (atom {}))

;; Queue messages for delivery
(defn send-html-fragment-to-client [client-id html-fragment]
  (swap! message-queue update client-id 
    (fn [messages] (conj (or messages []) html-fragment))))

;; Polling endpoint
(defn poll-messages [{:keys [params] :as req}]
  (let [client-id (get params :client-id)
        messages (get @message-queue client-id [])]
    (if (seq messages)
      (do
        (swap! message-queue dissoc client-id)
        (-> (apply str messages) resp/response (resp/content-type "text/html")))
      (-> "" resp/response (resp/content-type "text/html")))))
```

### Frontend (session.html)

```html
<div id="session-stream"
     hx-get="/ui/poll/{{cid}}"
     hx-trigger="load, every 2s"
     hx-target="#messages-body"
     hx-swap="beforeend">
```

### Example Usage

```clojure
;; In append-message! handler
(future
  (Thread/sleep 5000)
  (send-html-fragment-to-client client-id 
    (render-row {:role "Assistant" 
                 :content "hello 👋 (from SSE)" 
                 :created_at (java.util.Date.)})))
```

## Extending the System

### 1. Adding New Message Types

Create specialized sender functions:

```clojure
(defn send-notification [client-id message]
  (send-html-fragment-to-client client-id
    (render "fragments/notification.html" {:message message})))

(defn send-progress-update [client-id progress]
  (send-html-fragment-to-client client-id
    (render "fragments/progress.html" {:progress progress})))

(defn send-error-alert [client-id error]
  (send-html-fragment-to-client client-id
    (render "fragments/error.html" {:error error})))
```

### 2. Adding Priority Messages

Modify the queue to support priority:

```clojure
(defn send-priority-message [client-id html-fragment]
  (swap! message-queue update client-id 
    #(cons html-fragment (or % [])))) ; prepend high-priority

(defn send-normal-message [client-id html-fragment]
  (swap! message-queue update client-id 
    #(conj (or % []) html-fragment))) ; append normal priority
```

### 3. Multiple Polling Endpoints

Create specialized polling endpoints for different UI sections:

```clojure
;; Different queues for different purposes
(def notification-queue (atom {}))
(def progress-queue (atom {}))
(def chat-queue (atom {}))

;; Routes
(GET "/poll/notifications/:client-id" [] poll-notifications)
(GET "/poll/progress/:client-id" [] poll-progress)
(GET "/poll/chat/:client-id" [] poll-chat)
```

### 4. Configurable Polling Intervals

Add data attributes to control polling frequency:

```html
<!-- Fast polling for chat -->
<div hx-get="/ui/poll/chat/{{cid}}" 
     hx-trigger="load, every 1s">

<!-- Slow polling for notifications -->
<div hx-get="/ui/poll/notifications/{{cid}}" 
     hx-trigger="load, every 10s">
```

### 5. Message Persistence

Add database persistence for reliability:

```clojure
(defn send-html-fragment-to-client [client-id html-fragment]
  ;; Persist to database
  (db/save-pending-message {:client-id client-id 
                            :content html-fragment 
                            :created-at (Date.)})
  ;; Also queue in memory for immediate delivery
  (swap! message-queue update client-id 
    #(conj (or % []) html-fragment)))

(defn poll-messages [{:keys [params] :as req}]
  (let [client-id (get params :client-id)
        ;; Get from both memory and DB
        memory-messages (get @message-queue client-id [])
        db-messages (db/get-pending-messages client-id)]
    ;; ... handle delivery and cleanup
  ))
```

### 6. Message Filtering

Filter messages based on user permissions or preferences:

```clojure
(defn poll-messages [{:keys [params session] :as req}]
  (let [client-id (get params :client-id)
        user-id (get session :user-id)
        messages (get @message-queue client-id [])
        filtered-messages (filter-messages-for-user messages user-id)]
    ;; ... return filtered messages
  ))
```

## Best Practices

### 1. Always Return Valid Responses
```clojure
;; WRONG - returns nil on no messages
(when (seq messages) (resp/response content))

;; RIGHT - always returns response
(if (seq messages) 
  (resp/response content)
  (resp/response ""))
```

### 2. Handle Client Disconnection
```clojure
;; Clear old messages periodically
(defn cleanup-old-messages []
  (let [cutoff (- (System/currentTimeMillis) (* 5 60 1000))] ; 5 minutes
    (swap! message-queue 
      #(into {} (filter (fn [[k v]] (recent? v cutoff)) %)))))
```

### 3. Limit Message Queue Size
```clojure
(def MAX-QUEUE-SIZE 100)

(defn send-html-fragment-to-client [client-id html-fragment]
  (swap! message-queue update client-id 
    (fn [messages] 
      (let [new-messages (conj (or messages []) html-fragment)]
        (if (> (count new-messages) MAX-QUEUE-SIZE)
          (subvec new-messages (- (count new-messages) MAX-QUEUE-SIZE))
          new-messages)))))
```

### 4. Add Logging and Monitoring
```clojure
(defn poll-messages [{:keys [params] :as req}]
  (let [client-id (get params :client-id)
        messages (get @message-queue client-id [])]
    (when (seq messages)
      (log/info "Delivering" (count messages) "messages to" client-id))
    ;; ... rest of implementation
  ))
```

## Performance Considerations

1. **Polling Frequency**: Balance responsiveness vs server load
2. **Message Size**: Keep HTML fragments small
3. **Memory Usage**: Monitor queue sizes, implement cleanup
4. **Database Impact**: If persisting, use efficient queries
5. **Client Management**: Track active clients, cleanup inactive ones

## Migration Path to SSE

If you later want to upgrade to Server-Sent Events:

1. Keep polling as fallback
2. Add SSE capability detection
3. Modify `send-html-fragment-to-client` to use SSE when available
4. Maintain backward compatibility

## Testing

Test the polling system:

```bash
# Test empty polling
curl http://localhost:8061/ui/poll/test-client

# Queue a message and test delivery
# (requires running server and triggering send-html-fragment-to-client)
```

## Troubleshooting

Common issues:
- **404 errors**: Handler returning `nil` instead of response
- **Messages not appearing**: Check client-id matching
- **Memory leaks**: Implement queue cleanup
- **Slow performance**: Reduce polling frequency or message size
# LLM Event Persistence Using `messages`

## 1. Event callback -> `messages` ledger

`gen-ai-tool-framework` now emits deterministic `on-event` callbacks for the multi-turn tool loop. `agent-web` will pass a synchronous callback from the LLM controller into `multi-turn-talk`, and `agent-conversation-dbtier` will persist each callback event into the existing `messages` table.

User input rows are still inserted directly by `agent-web` before the LLM run starts. Those user rows and the callback-driven event rows live in the same table.

This makes `messages` the single durable conversation ledger for a chat session:
- the user-visible conversation
- the internal restart/replay transcript for the agent
- the full event log for observability, token accounting, tool activity, summaries, and failures

This avoids a new hot-path `conversation_events` table and avoids writing multiple tables per event.

If the server stops mid-run, the last persisted `messages` row tells us where execution stopped. Because the rows are ordered by `message_event_seq` within a `message_event_id` run, we can reconstruct the last safe transcript and decide whether the interruption happened before or after an LLM call or tool call.

## 2. How `messages` will be used

`messages` will be treated as an append-only ledger, not just a chat transcript.

Three projections will come from the same table:
- User view: only rows meant for the UI
- Replay transcript: only rows that the LLM should see on the next run
- Full audit log: all rows, including internal request/response/error rows

This is the core design choice: one durable write path, several filtered reads.

## 3. Schema direction for `messages`

The current schema already gives us most of what we need:
- `role`
- `content`
- `model_id`
- `finish_reason`
- `prompt_tokens`
- `completion_tokens`
- `tool_name`
- `tool_call_id`
- `parent_message_id`
- `meta`
- `message_kind`
- `message_event_id`
- `message_event_seq`

Recommended schema changes:
- Extend the `role` check to allow `event`
- Make `message_kind` the canonical classifier for every row
- Add `visible_to_user boolean not null default false`
- Add `included_in_llm_context boolean not null default false`
- Add a unique index on `(chat_session_id, message_event_id, message_event_seq)` for callback rows

Rationale:
- `role='event'` cleanly stores non-chat rows such as `llm_request`, `tool_error`, and `conversation_failed`
- `message_kind` gives us stable filtering semantics
- the two booleans make UI and replay queries simple and explicit
- the unique index gives idempotent replay and crash-safe retries for callback-driven rows

## 4. Row mapping

### Common mapping for callback-driven rows

For every persisted callback event:
- `chat_session_id` = current chat id
- `message_event_id` = framework `:run/id`
- `message_event_seq` = framework `:event/seq`
- `created_at` = event `:ts`
- `model_id` = chat model id, or summariser model id when the summary model differs
- `meta` = structured event payload that does not fit named columns

### Explicit user row mapping

User input is not emitted by `on-event`. It is inserted directly before the LLM call with:
- `role='user'`
- `message_kind='user_input'`
- `visible_to_user=true`
- `included_in_llm_context=true`
- `content` = submitted prompt text
- token columns left null

### Callback row mapping by event type

| Event type | `role` | `message_kind` | `visible_to_user` | `included_in_llm_context` | Important columns |
| --- | --- | --- | --- | --- | --- |
| `:conversation/started` | `event` | `conversation_started` | false | false | `meta` has run metadata and starting counts |
| `:llm/request` | `event` | `llm_request` | false | false | `meta` has request summary |
| `:llm/response` | `event` | `llm_response` | false | false | `finish_reason`, `prompt_tokens`, `completion_tokens`, `meta.usage` |
| `:message/assistant` with tool calls | `assistant` | `assistant_tool_request` | false | true | `content`, `finish_reason`, `meta.tool_calls` |
| `:message/assistant` final answer | `assistant` | `assistant_final` | true | true | `content`, `finish_reason` |
| `:tool/request` | `event` | `tool_request` | false | false | `tool_name`, `tool_call_id`, `parent_message_id`, `meta.arguments` |
| `:tool/response` | `event` | `tool_response` | false | false | `tool_name`, `tool_call_id`, `parent_message_id`, `meta.result` |
| `:tool/error` | `event` | `tool_error` | false | false | `tool_name`, `tool_call_id`, `parent_message_id`, `meta.error` |
| `:message/tool` | `tool` | `tool_message` | false | true | `tool_name`, `tool_call_id`, `parent_message_id`, `content` |
| `:summary/request` | `event` | `summary_request` | false | false | `meta` has threshold/cause |
| `:summary/generated` | `event` | `summary_generated` | false | false | `content` summary text, summary model metadata, summary tokens |
| `:message/system` for memory | `system` | `memory_system` | false | true | `content` is the injected memory message |
| `:llm/error` | `event` | `llm_error` | false | false | `meta.error`, provider details |
| `:conversation/completed` | `event` | `conversation_completed` | false | false | final status in `meta` |
| `:conversation/failed` | `event` | `conversation_failed` | false | false | failure data in `meta` |

Notes:
- `parent_message_id` should point back to the assistant tool-request row for tool request/response/error and tool message rows
- assistant tool calls should be stored in `meta.tool_calls`; the tool-message row is the actual tool output returned to the model
- summary generation is logged twice on purpose: once as an event row, once as the actual `memory_system` row that becomes part of later LLM context

## 5. User-visible conversation query

The user should only see their own messages and the assistant’s final answers.

Selection rule:
- `visible_to_user = true`
- ordered by `created_at`, then `message_id`

This returns only:
- `user_input`
- `assistant_final`

The UI should not show:
- assistant tool-request rows
- tool rows
- memory rows
- request/response/error event rows

This keeps the chat view simple even though the ledger stores much more detail.

## 6. Replay transcript for restart or retry

If the server is restarted or a conversation must be resumed, the next agent run should rebuild its transcript from rows where:
- `included_in_llm_context = true`
- ordered by `created_at`, then `message_id`

These rows map back into framework messages as follows:
- `user_input` -> `{:role "user" :content ...}`
- `assistant_tool_request` -> `{:role "assistant" :content ... :tool_calls ...}`
- `assistant_final` -> `{:role "assistant" :content ...}`
- `tool_message` -> `{:role "tool" :tool_call_id ... :content ...}`
- `memory_system` -> `{:role "system" :content ...}`

Rows excluded from replay:
- `conversation_started`
- `llm_request`
- `llm_response`
- `tool_request`
- `tool_response`
- `tool_error`
- `summary_request`
- `summary_generated`
- `llm_error`
- `conversation_completed`
- `conversation_failed`

Crash interpretation:
- last row is `llm_request` and no later `llm_response`: the process died while waiting on the provider
- last row is `tool_request` and no later `tool_response` or `tool_error`: the process died during tool execution
- last row is `conversation_failed`: the run aborted cleanly and the failure was persisted

## 7. Token accounting and cost analysis

This area must be exact.

Rules:
- The authoritative token source is the callback event payload, never guessed values
- `prompt_tokens` and `completion_tokens` are written only from provider or summariser usage data
- Transcript rows should not duplicate token values if that could cause double counting
- Cost queries should sum only token-bearing event rows, not all rows in `messages`
- No token counts are invented for normal tools

Recommended token-bearing rows:
- `llm_response`
- `summary_generated`, if the summariser returns usage

Session totals:
- update `chat_sessions.total_token_in` and `chat_sessions.total_token_out` only when a new unique token-bearing event row is inserted
- never update totals from the final assistant message row
- never hardcode tokens in `agent-web`

Important dependency:
- summary events must include token usage if summary costs matter
- if the current framework summary event does not carry usage yet, extend the summary event contract before wiring persistence

## 8. Tool call logging

Tool activity will be logged in the `messages` ledger in phase 1.

Stored data:
- `tool_name`
- `tool_call_id`
- arguments in `meta.arguments`
- raw tool request in `meta.raw_tool_call`
- tool result in `meta.result`
- tool error in `meta.error`
- tool output returned to the LLM in the `tool_message` row `content`

This captures:
- what tool was requested
- with what parameters
- what it returned
- what was actually appended back into the conversation

Phase 1 recommendation:
- do not synchronously write the separate `tool_calls` table on every event
- use `messages` as the hot-path source of truth
- add a later async projection into `tool_calls` only if cross-session analytics needs it

## 9. Summary event logging

Summary activity must also be visible in the ledger.

We will log:
- `summary_request`
- `summary_generated`
- `memory_system`

This allows us to answer:
- when a summary was triggered
- why it was triggered
- what summary text was produced
- what memory text was actually injected into the next prompt
- what the summary model cost was, when usage is available

## 10. Changes to `agent-conversation-dbtier`

### Protocol changes

`ConversationStore` should be extended with event-aware methods.

Keep:
- `append-message!` for explicit user message inserts
- `load-chat-messages` only if retained as a backward-compatible user-visible read

Add:
- `record-conversation-event! [this session-id event]`
  - Persist one normalized `on-event` callback into `messages`
  - Idempotent on `(chat_session_id, message_event_id, message_event_seq)`
- `load-user-visible-messages [this session-id]`
  - Return only rows for the UI chat view
- `load-llm-replay-messages [this session-id]`
  - Return the reconstructed transcript rows needed for `multi-turn-talk`

Optional helper if kept public:
- `increment-session-token-usage! [this session-id prompt_tokens completion_tokens]`
  - Only needed if token total updates are not folded into `record-conversation-event!`

### Data elements used by the protocol

The event persistence path will use:
- session id
- role
- content
- model id
- finish reason
- prompt tokens
- completion tokens
- tool name
- tool call id
- parent message id
- message kind
- visibility flag
- LLM-context flag
- run id
- event seq
- event timestamp
- structured event `meta`

### PostgreSQL implementation changes

`PgConversationStore` changes:
- fix `append-message!` to use `prompt_tokens` and `completion_tokens`, not the old renamed columns
- expand `append-message!` so it can write `message_kind`, `tool_*`, `finish_reason`, `meta`, and flags
- implement `record-conversation-event!` to map callback events into `messages`
- resolve `parent_message_id` by looking up the assistant tool-request row for the same `tool_call_id` and run
- update `chat_sessions.total_token_in/out` only for unique token-bearing event rows
- implement `load-user-visible-messages`
- implement `load-llm-replay-messages`

## 11. Changes to `agent-web`

### `agent_web.business.llm_controller`

Change because it is the LLM integration boundary.

Planned updates:
- pass `:on-event` into `multi-turn-talk`
- build the callback using the new dbtier event method
- keep inserting the direct `user_input` row before the LLM call
- stop inserting the final assistant row manually; it should come from `:message/assistant`
- stop hardcoding `token-in` and `token-out`
- load replay transcript from the new replay query, not from raw `role/content` rows

### `agent_web.business.sessions`

Change because session reads must now support more than one projection.

Planned updates:
- keep `append-message` for direct user rows
- route `list-messages` to the user-visible query
- add a wrapper for replay-transcript loading if needed by the controller

### `agent_web.ui.routes`

Change because the UI currently assumes every row in `messages` is displayable chat.

Planned updates:
- render only user-visible rows
- keep the current chat UI simple: user + assistant final answers only
- optionally add an admin or debug route later for the full ledger

## 12. Implementation order

1. Update the `messages` schema and indexes
2. Fix `append-message!` to match the real schema
3. Add dbtier event persistence and the two read projections
4. Wire `on-event` in `llm_controller`
5. Remove manual assistant insert and fake token values
6. Switch replay loading to the replay projection
7. Add tests for:
   - exact token persistence
   - tool request/response/error rows
   - summary rows
   - restart transcript reconstruction
   - idempotent duplicate event handling

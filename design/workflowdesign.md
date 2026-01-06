# Planner → Executor Workflow (with Review Gate)

> **Purpose** — Describe, step‑by‑step, how a project moves from idea to completion in the new multi‑agent system.  Each step lists **who acts**, **what happens**, and **which database rows are created/updated** (matching the Liquibase schema).

---

## 0. Legend of Actors

| Symbol             | Actor                                 | Typical Implementation              |
| ------------------ | ------------------------------------- | ----------------------------------- |
| **User**           | Human project owner                   | Web UI / CLI                        |
| **Planner‑LLM**    | Reasoning model (o3, Sonnet, …)       | Gen‑AI call via `ConversationStore` |
| **Scheduler**      | Deterministic orchestrator loop       | Clojure service                     |
| **Executor Agent** | Specialized coder / infra / NLP agent | Tool‑calling LLM + runtime          |
| **DB**             | PostgreSQL 15                         | Via `WorkflowStore` (next.jdbc)     |

---

## 1. Project Bootstrap

| Step | Who             | Action                                       | DB Impact                                    |
| ---- | --------------- | -------------------------------------------- | -------------------------------------------- |
| 1.1  | **User**        | Click **“New Project”**, enters title & goal | `projects` INSERT (`state='draft'`)          |
| 1.2  | **Planner‑LLM** | Auto‑creates first `planning_sessions` row   | `planning_sessions` (`status='in_progress'`) |

---

## 2. Planning Conversation

| Step | Who                    | Action                                         | DB Impact                                                                      |
| ---- | ---------------------- | ---------------------------------------------- | ------------------------------------------------------------------------------ |
| 2.1  | **User ⇆ Planner‑LLM** | Chat refining tasks; each exchange logged      | `messages` INSERT (+ `token_usage`)                                            |
| 2.2  | **Planner‑LLM**        | Proposes or edits task graph & deps            | no write yet                                                                   |
| 2.3  | **User**               | Accepts / edits / splits tasks until satisfied | —                                                                              |
| 2.4  | **User**               | Clicks **Accept Task** for each task           | `tasks` row per task (`state='todo'`, `iteration=0`)  `task_dependencies` rows |
| 2.5  | **User**               | Finalises planning session                     | `planning_sessions.status='finalized'`, `ended_at`                             |

---

## 3. Job Submission

| Step | Who      | Action               | DB Impact                 |
| ---- | -------- | -------------------- | ------------------------- |
| 3.1  | **User** | Click **Submit Job** | `projects.state='active'` |

---

## 4. Execution Loop

| Step | Who                | Action                         | DB Impact                                                              |
| ---- | ------------------ | ------------------------------ | ---------------------------------------------------------------------- |
| 4.1  | **Scheduler**      | Query `next-runnable-tasks`    | —                                                                      |
| 4.2  | **Executor Agent** | Starts task                    | `task_executions` INSERT (`status='running'`)                          |
| 4.3  | **Executor Agent** | Calls MCP tools                | `tool_calls` + `token_usage`                                           |
| 4.4  | **Executor Agent** | Finishes attempt               | `task_executions.status` → `'succeeded'` or `'failed'`; tokens updated |
| 4.5  | **Scheduler**      | Sets `tasks.state` accordingly | `'done'` or `'failed'` or `'awaiting_review'`                          |

---

## 5. **Review Gate** (per task)

| Step                                   | Who                                            | Action                                 | DB Impact                                               |
| -------------------------------------- | ---------------------------------------------- | -------------------------------------- | ------------------------------------------------------- |
| 5.1                                    | **Planner‑LLM**                                | Autogenerates summary + suggestions    | new `planning_sessions` (review) + first `messages` row |
| 5.2                                    | **User**                                       | Opens diff / artefacts, chats feedback | additional `messages` rows                              |
| 5.3                                    | **Planner‑LLM or User**                        | • Edit task prompt & `payload`         |                                                         |
| • Increase `iteration` or add subtasks |                                                |                                        |                                                         |
| • Adjust dependencies                  | `tasks` UPDATE or INSERT + `task_dependencies` |                                        |                                                         |
| 5.4                                    | **User**                                       | Clicks **Accept Revised Task(s)**      | reset `tasks.state='todo'`                              |
| 5.5                                    | **Scheduler**                                  | Loop back to **4.1**                   | —                                                       |

> *If review not required, set **`tasks.review_required=false`** and skip section 5.*

---

## 6. Project Completion

| Step | Who           | Action                                       | DB Impact                                              |
| ---- | ------------- | -------------------------------------------- | ------------------------------------------------------ |
| 6.1  | **Scheduler** | Detects no remaining `tasks.state <> 'done'` | —                                                      |
| 6.2  | **System**    | Marks project complete                       | `projects.state='complete'`, `completed_at` (optional) |

---

## 7. Reporting & Cost

* `token_usage` provides per‑project and per‑task cost:

  ```sql
  SELECT SUM(token_in) AS prompt, SUM(token_out) AS completion, SUM(usd_spent) AS cost
    FROM token_usage WHERE project_id=:pid;
  ```
* `task_history` helper returns all attempts & tool calls for audits.

---

### Minimal Schema Tweaks (if desired)

* `tasks.review_required boolean DEFAULT true`
* `tasks.accepted_at timestamptz` (user click timestamp)

---

**That’s the full lifecycle—ready for implementation!**


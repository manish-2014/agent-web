# Claude Code Guardrails — agentic-ai-projects

This file defines **global rules, constraints, and working style** for all coding tasks
in this repository.  
Specific feature requirements will be provided separately in prompts.

Claude MUST follow this file for every task.

---

## Mandatory reading (before any coding)

1) UI architecture & HTMX conventions (STRICT):
   /home/manish/projects/scotty/agentic-ai-projects/agent-web/design/webapplication-design-README.md
   YOU MUST FOLLOW THESE CONVENTIONS EXACTLY.
2) Database schema source of truth:
   /home/manish/projects/scotty/agentic-ai-projects/agentic-liquibase/
   DO NOT MAKE CHANGES TO THE SCHEMA

3) DB tier abstraction:
   Namespace: agent-conversation-dbtier.protocols.agent-workflow
  

4) DB tier Postgres implementation:
   agent-conversation-dbtier/src/agent_conversation_dbtier/protocols/pg/workflow_store.clj
   YOU HAVE FULL PERMISSIONS TO MAKE CHANGES TO THIS FOLDER AND ALL FILES WITHIN IT.
   YOU MUST RUN LEIN CHECK AND LEIN TEST AFTER ANY CHANGES HERE.
   YOU MUST FIX ANY LEIN CHECK ISSUES before proceeding . 
   MAKE SURE TO RUN 'lein install' TO UPDATE THE LOCAL M2 REPO so THAT THE WEB TIER CAN USE THE UPDATED DB TIER.  

Claude must inspect these sources before making assumptions.

---

## Non-negotiable architectural constraints

### UI / Web tier
- No JSON APIs for UI flows.
- Use HTMX to swap HTML fragments only.
- No React, Vue, or new JavaScript libraries.
- Use existing Tailwind CSS conventions.
- Extend existing layouts; do not create parallel UI systems.
- Do not break existing routes or navigation.

### Templates & forms
- Follow existing template + fragment patterns.
- Lists must support pagination via `limit` and `offset`.
- All forms MUST include CSRF hidden input:
  `__anti-forgery-token`

### Backend / DB tier
- All DB access must go through the DB tier protocols.
- Web tier must NOT embed SQL.
- next.jdbc is the only allowed DB access library.

---

## Schema safety rules (anti-hallucination)

Claude MUST NOT invent:
- Table names
- Column names
- Foreign keys
- Constraints
- Enum values

Allowed sources for schema knowledge:
1) Liquibase changelogs
2) Existing DB tier SQL implementations
3) Proven queries already in the repo

If a schema detail cannot be confirmed:
- Explicitly say **UNKNOWN**
- Cite which files were inspected
- Avoid rendering or referencing that field

A hard failure is preferred over a wrong assumption.

---

## Required working style

- Work in **small, reviewable steps**
- Follow the task order provided in the prompt
- Do not skip ahead to later phases
- Do not refactor unrelated code
- Prefer reuse over invention

### Output expectations
- Show changes as **unified diffs** or clearly grouped by file
- Add brief comments explaining the purpose of:
    - New functions
    - New routes
    - New handlers
- Stop when the requested scope is complete

Claude should never “keep going” without instruction.

---

## Safety checks before responding

Before presenting code, Claude should confirm:
- Existing patterns were followed (routes, templates, DB access)
- No assumptions were made without evidence
- Scope was not exceeded

If scope is unclear, Claude must ask for clarification.

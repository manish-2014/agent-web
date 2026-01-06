# Repository Guidelines

## Project Structure & Module Organization
- `src/agent_web/` contains Clojure source: entry `core.clj`, routes in `handler.clj` and `ui/routes.clj`, and domain logic in `business/`.
- Templates are in `resources/templates/` with HTMX fragments in `resources/templates/fragments/`.
- Environment configs are in `resources/dev/` and `resources/test/`; tests are in `test/agent_web/`.

## Build, Test, and Development Commands
- `lein ring server`: run the web server in dev mode (per README).
- `./start.sh`: clean, compile, then run with the `localqa1` profile.
- `./repl.sh`: start a REPL with the `localqa1` profile.
- `lein test`: run the Clojure test suite.

## Coding Style & Naming Conventions
- Indentation: 2 spaces, no tabs. Keep lines concise and idiomatic for Clojure.
- Namespaces use hyphenated names in code and underscore paths on disk (e.g., `agent-web.handler` in `src/agent_web/handler.clj`).
- Prefer small, focused functions and keep route handlers thin; follow existing patterns in `src/agent_web/`.

## Testing Guidelines
- Tests use `clojure.test` and `ring.mock` (see `test/agent_web/handler_test.clj`); run with `lein test` or `lein with-profile test test`.

## Commit & Pull Request Guidelines
- No Git history is available in this workspace, so use clear, imperative commit summaries and include PR descriptions, test notes, and UI screenshots.

## Configuration & Operational Notes
- Profiles are defined in `profiles.clj`; `localqa1` adds dev resources and ring-devel.
- Keep environment-specific config in `resources/dev/` or `resources/test/` rather than hardcoding.

## UI & HTMX Workflow (Required)
- Layout → shell → fragment: `resources/templates/layout.html` is the master layout. Page shells must `{% extends "layout.html" %}` and include `{% include "fragments/breadcrumbs.html" %}`; fragments never extend the layout.
- Shells lazy-load content: include a container with `hx-trigger="load"` and `hx-get` pointing to a fragment route; the fragment returns only the list/detail HTML.
- Breadcrumbs are defined in the route handler and passed as `:breadcrumbs`; the current page has a nil URL.
- List pages: create a fragment with pager (`limit`/`offset`), a shell that loads it, and two routes (`/ui/...` shell + `/ui/fragments/...` fragment).
- Detail fragments: use `hx-get` from a list row/button to a fragment route and render only the detail body (no layout).
- Forms and mutations must include CSRF and use `workflow-store` via `agent-web.business.*`; never embed SQL in UI routes.
- See `design/webapplication-design-README.md` and `CLAUDE.md` for full UI conventions and constraints.

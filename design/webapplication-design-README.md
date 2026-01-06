Here is the updated documentation. I have integrated the new sections on breadcrumbs, page composition, and detailed guides for creating list pages and detail fragments based on the patterns found in your `routes.clj` and templates.

---

# Agent-Web UI Documentation

## 1. Overview

The Agent-Web UI is a server-side rendered application built with **Clojure**. It avoids complex client-side SPA frameworks in favor of a simpler, hypermedia-driven architecture using:

* **Ring/Compojure**: For HTTP routing and handling.
* **Selmer**: For server-side HTML templating (Django/Jinja-style syntax).
* **HTMX**: For dynamic interactivity (partial page reloads, AJAX form submissions) without writing custom JavaScript.
* **Tailwind CSS**: For utility-first styling (currently loaded via CDN).

## 2. Page Construction & Composition

The UI is assembled hierarchically. Understanding this composition is key to knowing where to place your HTML.

### Page Composition Hierarchy

The final HTML served to the browser is usually constructed in three layers:

1. **The Layout (`layout.html`)**: The outer shell. It handles the `<html>`, `<head>`, global CSS/JS imports, and the top-level navigation bar.


2. **The Page Shell (e.g., `projects.html`)**: This file extends the layout. It provides the page title, breadcrumbs, and the main container `<div>` where the content will live.


3. **The Fragment (e.g., `fragments/projects.html`)**: This is the actual data content (tables, lists, forms). It is loaded into the Page Shell via HTMX.



### A. The Layout (`layout.html`)

This is the master template. It defines the global structure and includes a content placeholder `{% block body %}` where child pages inject their specific content.

### B. Full Pages (The "Shell")

These templates represent a complete URL destination (e.g., `/ui/projects`).

*
**Rule:** They **must** extend the layout using `{% extends "layout.html" %}`.


* **Purpose:** They set up the "frame" for the user. They rarely contain data loops themselves; instead, they contain an empty `div` with an `hx-trigger="load"` attribute to fetch the data fragment immediately.



### C. UI Fragments

These are partial HTML chunks.

* **Rule:** They contain **only** the specific HTML needed (e.g., a `<table>` or a `<tr>`). They **do NOT** extend `layout.html`.


* **Purpose:** Used for dynamic lists, pagination updates, tab switching, and chat streams.

### Decision Guide: Page vs. Fragment

| Scenario | Create a **Full Page** | Create a **Fragment** |
| --- | --- | --- |
| **User URL** | The user needs a bookmarkable URL (e.g. `/ui/projects`). | The user is clicking a button or tab inside a page. |
| **Navigation** | Appears in the top nav bar. | Appears inside a content box or modal. |
| **HTMX** | Is the *target* of a full page load. | Is the *response* to an `hx-get` request. |
| **Breadcrumbs** | **Yes**, defines the breadcrumb path. | **No**, inherits context from the parent. |

---

## 3. How to Create New UI Components

### Adding Breadcrumbs to a Page

Breadcrumbs provide navigation hierarchy. They are defined in the route handler and rendered in the template.

**1. The Route Handler (`routes.clj`)**
Use the `make-crumbs` helper (if available) or construct a vector of maps. Pass this to the `render` function.

* **Label**: The text to display.
* **URL**: The link destination (`nil` if it's the current active page).

```clojure
(defn my-page-shell [_]
  (render "my_page.html"
          {:breadcrumbs [{:label "Home" :url "/ui"}
                         {:label "My Page" :url nil}]})) ;; Current page has nil URL

```

**2. The Template (`my_page.html`)**
Include the breadcrumbs fragment at the very top of your `{% block body %}`.

```html
{% extends "layout.html" %}
{% block body %}
    {% include "fragments/breadcrumbs.html" %}
    <h1>My Page Title</h1>
    ...
{% endblock %}

```

---

### Workflow: Adding a New "List" Page

*Example: Creating a page to list "Invoices".*

**1. Create the Fragment (`resources/templates/fragments/invoices.html`)**
This contains the table and pagination controls. It expects `rows` and pagination data in its context.

```html
<div id="invoice-list">
  <table>
    {% for i in rows %}
       <tr><td>{{i.id}}</td><td>{{i.amount}}</td></tr>
    {% endfor %}
  </table>
  </div>

```

**2. Create the Page Shell (`resources/templates/invoices.html`)**
This extends the layout and lazy-loads the fragment.

```html
{% extends "layout.html" %}
{% block body %}
    {% include "fragments/breadcrumbs.html" %}
    <h1>Invoices</h1>
    <div hx-get="/ui/fragments/invoices?limit=10&offset=0"
         hx-trigger="load"
         hx-swap="outerHTML">
        Loading...
    </div>
{% endblock %}

```

**3. Define Handlers (`ui/routes.clj`)**
You need two handlers: one for the shell (HTML page) and one for the data (HTML fragment).

```clojure
;; 1. Shell Handler
(defn invoices-shell [_]
  (render "invoices.html"
          {:breadcrumbs [{:label "Home" :url "/ui"} {:label "Invoices" :url nil}]}))

;; 2. Fragment Handler
(defn invoices-fragment [{ws :workflow-store {l "limit" o "offset"} :query-params}]
  (let [limit (parse-int l 10)
        offset (parse-int o 0)
        rows (business.invoices/list-invoices ws limit offset)] ;; Call business logic
    (render "fragments/invoices.html"
            {:rows rows
             :limit limit
             :offset offset})))

```

**4. Register Routes**

```clojure
(GET "/invoices" [] invoices-shell)
(GET "/fragments/invoices" [] invoices-fragment)

```

---

### Workflow: Creating a Detail Fragment

*Example: Clicking an item in a list to see its details without reloading the page.*

**1. Create the Fragment (`resources/templates/fragments/invoice_detail.html`)**
Display the single item's data.

```html
<div class="border p-4">
    <h2>Invoice #{{invoice.id}}</h2>
    <p>Amount: {{invoice.amount}}</p>
    <button hx-get="/ui/fragments/invoices" hx-target="#main">Back</button>
</div>

```

**2. Define Handler (`ui/routes.clj`)**
Fetch the specific item by ID.

```clojure
(defn invoice-detail-fragment [{{id :invoice-id} :params ws :workflow-store}]
  (if-let [inv (business.invoices/get-invoice ws id)]
    (render "fragments/invoice_detail.html" {:invoice inv})
    (resp/not-found "Invoice not found")))

```

**3. Register Route**

```clojure
(GET "/fragments/invoices/:invoice-id" [] invoice-detail-fragment)

```

---

## 4. Security: CSRF Handling

The application uses **Ring Anti-Forgery** middleware. Every `POST`, `PUT`, or `DELETE` request must include a valid token.

1.
**Forms:** Include `<input type="hidden" name="__anti-forgery-token" value="{{ csrf }}">`.


2.
**HTMX:** Use `hx-headers='{"X-CSRF-Token": "{{csrf}}"}'`.



## 5. Data Access: The Workflow Store

1.
**Injection:** The `workflow-store` (aliased as `ws`) is injected into requests via middleware.


2.
**Usage:** Destructure `ws` in your route handler: `(defn handler [{ws :workflow-store}] ...)`.


3. **Layering:** Pass `ws` to functions in the `agent-web.business.*` namespace. Do not call SQL directly from the UI layer.



## 6. Directory Structure

```
src/agent_web/
├── core.clj           # App entry point
├── handler.clj        # Middleware stack and route composition
├── ui/
│   └── routes.clj     # UI-specific route definitions and rendering logic
├── business/          # Logic bridging Web <-> Database
│   ├── projects.clj
│   ├── sessions.clj
│   └── tasks.clj
resources/templates/
├── layout.html        # Master template
├── home.html          # Full page example
├── fragments/         # Reusable UI parts
│   ├── breadcrumbs.html # Breadcrumb navigation component
│   ├── session.html
│   └── message_row.html

```
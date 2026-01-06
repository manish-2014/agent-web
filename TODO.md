# TODO

The API routes have been stubbed out and are pointing to placeholder functions in the business logic layer. The next step is to implement the actual business logic for each of these functions.

## Business Logic Implementation

You need to add your business logic to the following files:

-   `src/agent_web/business/projects.clj`
-   `src/agent_web/business/sessions.clj`
-   `src/agent_web/business/tasks.clj`

### `projects.clj`

-   `create-project`: Implement logic to create a new project.
-   `list-projects`: Implement logic to retrieve a list of projects.
-   `get-project`: Implement logic to retrieve a single project by its ID.
-   `update-project-state`: Implement logic to update the state of a project.
-   `submit-project`: Implement logic to move a project into an active state.

### `sessions.clj`

-   `start-session`: Implement logic to begin a new planning or review session.
-   `append-message`: Implement logic to add a message to a session's dialogue.
-   `finalize-session`: Implement logic to close out a session.

### `tasks.clj`

-   `bulk-create-or-update-tasks`: Implement logic for batch creation and updates of tasks.
-   `list-tasks`: Implement logic to retrieve tasks for a specific project.
-   `update-task`: Implement logic to update a single task.
-   `accept-task`: Implement logic to mark a task as approved by the user.
-   `get-task-history`: Implement logic to retrieve the execution history for a task.
-   `get-runnable-tasks`: Implement logic to get the next tasks that can be executed.

## Testing

After implementing the business logic, you should expand the tests in `test/agent_web/handler_test.clj` to verify the correctness of your implementations, not just the HTTP status codes.

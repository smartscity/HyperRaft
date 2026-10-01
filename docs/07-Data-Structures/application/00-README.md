# Application Data Structures

Business contracts and deterministic application execution; one StateMachine owns each Group-local state and its snapshot lifecycle.

| Definition | Purpose |
|---|---|
| [`Command`](12-Command.md) | See **Purpose and usage** in the definition. |
| [`Query`](13-Query.md) | See **Purpose and usage** in the definition. |
| [`Result`](15-Result.md) | Business query result, distinct from communication Response. |
| [`StateMachine`](16-StateMachine.md) | Private state, initialize, deterministic void apply, read-only query, capture/restore and close. |
| [`ApplicationEvent`](21-ApplicationEvent.md) | See **Purpose and usage** in the definition. |
| [`EventEmitter`](34-EventEmitter.md) | See **Purpose and usage** in the definition. |

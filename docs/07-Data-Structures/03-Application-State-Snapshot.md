# Application State and Snapshot Data Structures

## ManagedState<S>

ManagedState is the Application State lifecycle / Snapshot boundary, not the normal Query path.

| Field | Type | Required | Description |
|---|---|---|---|
| lifecycle state | implementation-defined | Yes | Capture/restore/release implementation state |

## Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last applied Log index represented by the Snapshot |
| `term` | `long` | Yes | Term at Snapshot index |
| `configuration` | `Configuration` | Yes | Configuration at Snapshot position |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |

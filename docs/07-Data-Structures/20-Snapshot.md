# Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last applied Log index represented by Snapshot |
| `term` | `long` | Yes | Term at Snapshot index |
| `configuration` | `Configuration` | Yes | Configuration at Snapshot position |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |

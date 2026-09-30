# Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last applied Log index represented by Snapshot |
| `term` | `long` | Yes | Term at Snapshot index |
| `membership` | `GroupMembershipConfig` | Yes | Committed membership and active joint-transition metadata, if any, at Snapshot index |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |

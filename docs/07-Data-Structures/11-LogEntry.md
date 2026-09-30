# LogEntry

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Position within Group Log |
| `term` | `long` | Yes | Raft term in which entry was created |
| `kind` | `EntryKind` | Yes | Semantic entry type |
| `payload` | TBD | Depends | Data associated with entry kind |

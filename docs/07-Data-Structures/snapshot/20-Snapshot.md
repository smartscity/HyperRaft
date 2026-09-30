# Snapshot

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last applied Log index represented by Snapshot |
| `term` | `long` | Yes | Term at Snapshot index |
| `membership` | `GroupMembershipConfig` | Yes | Committed membership and active joint-transition metadata, if any, at Snapshot index |
| `applicationState` | `S / Handle` | Yes | Recoverable application state |

## Purpose and usage

Versioned checkpoint of application state plus exact Raft/membership boundary. **Domain:** `snapshot`. **Module:** `hyperraft-storage; hyperraft-api metadata`. **Where used:** [`07-Recovery-Flow.md`](../../flows/07-Recovery-Flow.md). See the [domain index](00-README.md) for neighboring structures.

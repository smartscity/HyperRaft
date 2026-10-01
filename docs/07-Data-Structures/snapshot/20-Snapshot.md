# Snapshot

**Purpose and usage.** Verified durable recovery artifact at one applied Log position, including the effective GroupMembership at that boundary. **Package:** `storage.snapshot`; **module:** `hyperraft-storage`. StorageAgent publishes it atomically; StateAgent restores its validated application contents before Group readiness. Its file lifetime follows retention and recovery rules. See [snapshot flow](../../uml/06-Snapshot-Sequence.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `index` | `long` | Yes | Last applied Log index represented by Snapshot |
| `term` | `long` | Yes | Term at Snapshot index |
| `membership` | `GroupMembership` | Yes | Exact effective Stable/Joint rule and configuration-log index at Snapshot boundary; pending transitions are recovered from the retained Log |
| `applicationState` | `SnapshotChunks` | Yes | Bounded owned source of encoded application-state chunks in the verified artifact; a distinct initialized StateMachine restores it only from a verified reader |

## Purpose and usage

Versioned checkpoint of application state plus exact Raft/membership boundary. **Domain:** `snapshot`. **Module:** `hyperraft-storage; hyperraft-api metadata`. **Where used:** [`07-Recovery-Flow.md`](../../flows/07-Recovery-Flow.md). See the [domain index](00-README.md) for neighboring structures.

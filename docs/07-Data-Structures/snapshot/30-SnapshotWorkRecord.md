# SnapshotWorkRecord

| Property | Value |
|---|---|
| Producer | `StateAgent` |
| Consumer | `SnapshotAgent` |
| Minimum fields | GroupId, Snapshot handle, generation |

Exact physical word layout is frozen before implementation.

## Purpose and usage

Bounded background snapshot execution handoff with explicit ownership. **Domain:** `snapshot`. **Module:** `hyperraft-runtime`. **Where used:** [`07-Recovery-Flow.md`](../../flows/07-Recovery-Flow.md). See the [domain index](00-README.md) for neighboring structures.

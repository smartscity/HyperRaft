# SnapshotWorkRecord

| Property | Value |
|---|---|
| Producer | `StateAgent` |
| Consumer | `SnapshotAgent` |
| Minimum fields | GroupId, business Snapshot read lease, immutable SnapshotMetadata, generation, return token |

Exact physical word layout is frozen before implementation.

## Purpose and usage

Bounded background snapshot execution handoff with explicit ownership. The business Snapshot contains no Raft position; the paired Runtime metadata binds it to the fixed applied boundary. SnapshotAgent/Codec returns a terminal completion so StateAgent can close the Snapshot after the last consumer. **Domain:** `snapshot`. **Module:** `hyperraft-runtime`. **Where used:** [Snapshot LLD](../../14-Code-Level-Design/13-Snapshot-Install.md). See the [domain index](00-README.md) for neighboring structures.

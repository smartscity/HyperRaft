# SnapshotMetadata

**Purpose and usage.** Runtime-owned logical binding between a captured business [Snapshot](20-Snapshot.md) and its Raft recovery boundary. **Package:** `runtime.snapshot`; **module:** `hyperraft-runtime`. StateAgent fixes the finalized applied boundary before `StateMachine.capture()` and seals this immutable metadata with the returned Snapshot in one bounded `SnapshotWorkRecord`. It is never passed to business code.

The term and membership facts are supplied as immutable, generation-matched evidence by ReplicaAgent through the existing bounded handoff. If that evidence is unavailable, Runtime defers capture; StateAgent never reads another Agent's mutable consensus state or blocks for it.

| Field | Type | Meaning |
|---|---|---|
| `groupId` | `GroupId` | Local Group identity |
| `snapshotId` | `String` | Runtime-minted candidate identity; not a business property |
| `logIndex` | `long` | Exact Raft Log boundary represented by the captured state |
| `term` | `long` | Term at `logIndex`, read from the verified Log |
| `appliedIndex` | `long` | StateAgent finalized applied boundary at capture; equals `logIndex` for a publishable checkpoint |
| `membership` | `GroupMembership` | Effective Stable/Joint configuration at that boundary, including configurationLogIndex |
| `executionProfileId` / `eventProfileId` | stable IDs | Existing pinned Command codec and Runtime output replay profiles; no business publisher/mapper |
| `dedupBoundary` / `eventBoundary` | bounded descriptors | Recovery sections aligned with the same applied boundary |

SnapshotAgent/Codec projects this logical metadata into the existing versioned `SnapshotManifest`; StorageAgent atomically publishes the encoded chunks and manifest. For the existing v1 physical format, `appliedIndex == logIndex == includedIndex` is verified and appliedIndex is reconstructed from includedIndex; this API change does not add a wire field or change family IDs. `SnapshotManifest` is the physical persisted schema; `SnapshotMetadata` is not a second business Snapshot. Readers verify manifest integrity, compatibility, membership and the committed replay boundary before Codec produces a business Snapshot. A stale or mismatched metadata/artifact pair is rejected, never restored as an empty state. See [capture/install algorithm](../../14-Code-Level-Design/13-Snapshot-Install.md).

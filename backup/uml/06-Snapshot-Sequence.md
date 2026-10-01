# Snapshot Sequence UML

**Purpose:** capture a stable business Snapshot at an exact applied-state boundary, with Runtime-owned Raft metadata, without blocking normal Raft replication for encoding or upload.

```mermaid
sequenceDiagram
    autonumber
    participant SA as StateAgent
    participant SM as StateMachine
    participant RT as Runtime SnapshotMetadata
    participant SPA as SnapshotAgent
    participant C as Codec
    participant STA as StorageAgent
    participant AA as ArchiveAgent

    SA->>SA: fix finalized appliedIndex S, no pending finalization
    SA->>SM: capture()
    SM-->>SA: stable business Snapshot
    SA->>RT: bind snapshotId, logIndex S, termAt S, appliedIndex S, membershipAt S
    RT-->>SA: immutable SnapshotMetadata
    SA->>SPA: enqueue SnapshotWorkRecord(Snapshot, metadata)
    SPA->>C: encode business Snapshot with pinned profile
    C-->>SPA: bounded encoded chunks
    SPA->>SPA: LZ4 compress and build manifest from Runtime metadata
    SPA->>SPA: verify snapshot content and metadata integrity
    SPA->>STA: persist temporary snapshot and manifest
    STA-->>SPA: durability completion or failure
    alt Local snapshot verified and durable
        SPA->>STA: atomically publish snapshot manifest/commit marker
        STA-->>SPA: durable published snapshot
        SPA-->>SA: snapshot success at captured index
        opt Archive enabled
            SPA->>AA: enqueue archived copy of published snapshot
            AA-->>SPA: archived or retryable failure
        end
    else Snapshot persistence or verification fails
        SPA-->>SA: snapshot failure, retain previous published snapshot
    end
    SPA-->>SA: release completion after last local consumer
    SA->>SA: close business Snapshot after final consumer
    Note over SA,SM: On later shutdown, close StateMachine after all Snapshots closed
```

The business Snapshot and separate Runtime metadata must describe one valid recoverable boundary, including appliedIndex, effective GroupMembership and its configurationLogIndex, event profile and other recovery facts. No Raft field enters the business Snapshot. Do not publish an incomplete artifact or garbage-collect required WAL before the replacement artifact is durable and verified. Archival failures follow archive policy. The business value and release contract is [Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md); the binding is [SnapshotMetadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md).

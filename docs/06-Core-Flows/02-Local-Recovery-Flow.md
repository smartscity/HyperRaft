# Local Recovery Flow

Server assembly creates a distinct fresh StateMachine for each hosted typed
Group. It opens election metadata, the Group's segmented log, and Snapshot
storage before any State worker, peer transport, election timer, or client RPC
starts. A failure aborts assembly; no partially recovered Replica enters the
protocol.

```mermaid
sequenceDiagram
    participant SA as ServerAssembler
    participant LS as FileLogStorage
    participant SG as SegmentCatalog
    participant RC as ReplicaRecovery
    participant SS as SnapshotStorage
    participant ML as MembershipLog
    participant SM as Fresh StateMachine
    participant RR as ReplicaRuntime

    SA->>LS: open Group log
    LS->>SG: discover segments, validate published records
    SG-->>LS: rebuild offset and term index
    LS-->>SA: durable boundary and commitIndex
    SA->>RC: recover(metadata, log, applier, snapshots)
    RC->>SS: read latest verified Snapshot descriptor
    RC->>ML: validate matching retained membership before compaction
    RC->>LS: reconcile Snapshot boundary if necessary
    RC->>SS: open verified payload
    RC->>SM: readSnapshot then restore
    loop retained entries through committed boundary
        RC->>LS: entry(index)
        RC->>SM: decode and apply DATA
    end
    RC-->>SA: RecoveryResult with appliedIndex
    SA->>ML: recover effective membership from Snapshot and retained suffix
    SA->>RR: assemble recovered Replica before admission
```

The log metadata explicitly stores `lastIndex` and `commitIndex`; durable
append does not imply commit. `ReplicaRecovery` replays only through the
durable committed boundary. Uncommitted entries are validated by Storage and
remain available for Raft conflict repair, never business apply. A committed
record gap, invalid term/index, checksum failure, Snapshot conflict, decode
failure, or StateMachine failure stops startup. Recovery uses shared assembly
work; it creates no per-Group thread.

## Crash boundaries

The [Segmented Log Format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)
owns the exact bytes and durability order. The flow-level outcomes are:

| Point | Safe restart action |
| --- | --- |
| Election metadata temporary replacement | Ignore the incomplete `.tmp` and restore the previous valid term/vote. |
| Segment created before log metadata publication | Remove the orphan segment; no accepted entry is lost. |
| Partial or complete record beyond durable `lastIndex` | Trim the unpublished active tail; no ACK was sent for it. |
| Missing or damaged record at/below durable `lastIndex` | Fail closed before protocol startup. |
| Append durable but commit metadata unchanged | Keep the uncommitted suffix without applying it. |
| Commit metadata replacement interrupted | Use the old or new atomically published commit boundary, never a partial value. |
| Snapshot published before log compaction | Check matching retained membership evidence first, then reconcile and retain a matching suffix. Missing or inconsistent configuration metadata fails with MEMBERSHIP_CORRUPTION before deleting the evidence. |
| Shutdown drains publication but skips live activation | Restore the published image into a fresh StateMachine; reconstruct membership from the checkpoint plus retained configurations. A Joint baseline and uncommitted Stable suffix remain distinct; truncating the latter restores Joint. |
| Prefix boundary published before deletion | Ignore/delete whole obsolete segments; preserve boundary term. |
| Suffix bound published before physical cleanup | Trim records above the durable last index. |
| Crash during replay | Discard the process-local StateMachine and replay into a fresh instance. |

The Raft paper describes `commitIndex` as volatile because a follower can
relearn it from its leader. HyperRaft persists a local committed boundary so
startup can safely replay before joining the protocol. This is local evidence
of an already established commit, never a guess derived from the log end.

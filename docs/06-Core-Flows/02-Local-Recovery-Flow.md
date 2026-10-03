# Local Recovery Flow

## Current phase: restart and replay without snapshots

Server assembly creates a distinct, empty StateMachine for each hosted typed Group. It opens
the Group's election metadata and atomic log image, then asks `ReplicaRecovery` to validate
and replay that Group before any State worker, peer transport, election timer, or client RPC
starts. A failure aborts Server assembly; no partially recovered Replica enters the protocol.

```mermaid
sequenceDiagram
    participant SA as ServerAssembler
    participant RC as ReplicaRecovery
    participant MS as ElectionMetadataStorage
    participant LS as LogStorage
    participant SM as Fresh StateMachine
    participant AG as ApplyGroup
    participant RR as ReplicaRuntime

    SA->>LS: open and validate atomic log image
    SA->>RC: recover(metadata, log, applier)
    RC->>MS: load term and vote
    RC->>LS: inspect lastIndex, lastTerm, commitIndex
    loop index 1 through committed boundary
        RC->>LS: entry(index)
        RC->>SM: decode and apply DATA (skip business apply for NO_OP)
        RC->>RC: advance appliedIndex after success
    end
    RC-->>SA: immutable RecoveryResult
    SA->>AG: install replayed appliedIndex before stripe starts
    SA->>RR: assemble with recovered election state
    RR-->>SA: unstarted, recovered Replica
```

The atomic log image stores the committed boundary and entries together. A durable append
can leave `lastIndex > commitIndex`; recovery never infers commit from the log end or a
quorum guess. A durable commit update can precede apply, so replay starts at index 1 for a
new StateMachine and advances the recovered applied position only after each success.
Missing committed entries, invalid indices or terms, corrupt files, decode errors, and
StateMachine failures stop recovery. The persisted uncommitted suffix remains available
for normal Raft conflict repair after startup, but never reaches business apply.

The existing Server and Replica lifecycle states gate protocol admission. Recovery occurs
before they transition to running; there is no second recovery lifecycle or per-Group thread.
Snapshots, installation, and compaction belong to a later phase.

## Crash boundaries

The file adapter writes a temporary image, forces it, atomically renames it,
and forces the containing directory. The main file is a checksum-checked image;
an abandoned `.tmp` file has no authority. An interrupted replacement can leave
either the previous durable image or the new image visible on restart.

| Point | Disk may contain | Safe restart action |
|---|---|---|
| A. Metadata write before durable replacement | Prior term/vote and an incomplete temporary image | Ignore `.tmp`; use prior metadata. No vote/grant was sent for the unfinished write. |
| B. Metadata replacement complete | New term/vote | Restore both together; do not grant a second vote in that term. |
| C. Log append before durable replacement | Prior log image and an incomplete temporary image | Ignore `.tmp`; rejoin using prior log. No durability ACK was sent. |
| D. Log append complete | New entry in log, possibly above commit boundary | Keep the entry for conflict repair; do not replay it without committed evidence. |
| E. Replication quorum reached | Entry may exist on a majority while local committed image is still older | Replay only the local durable boundary; the new leader's Raft commit and replication path can establish more later. |
| F. Commit boundary replacement | Previous image or new image with raised `commitIndex` | Replay whichever valid boundary is durable; never infer commit from `lastIndex`. |
| G. Commit durable before StateMachine apply | New committed boundary, stale in-memory applied position | Create a new StateMachine and replay through the durable boundary. |
| H. Crash during replay | Durable files unchanged, partial process-local StateMachine lost | Start from a fresh instance and replay from index 1. Any replay failure stops startup. |
| I. Replay complete before Runtime starts | Valid durable files and a fully rebuilt process-local StateMachine | Install the actual applied position, then open protocol admission. |

The [Raft paper](https://raft.github.io/raft.pdf) lists `commitIndex` as volatile
because a follower can relearn it from its leader. HyperRaft persists a local
committed boundary in the atomic log image so startup can safely replay before
joining the protocol. This is local evidence of an already established commit;
it is never computed from durable append or a guess about other replicas.

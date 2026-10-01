# StateAgent

`StateAgent` is the single-writer executor for Application State of many assigned Groups.

For each local Group, StateAgent invokes the registered `Supplier<? extends StateMachine>` once on its owner. Startup schedules all local creations and reports their object identities through bounded completions; NodeRuntime rejects duplicates across Groups before scheduling any initialization. The StateAgent continues processing its mailbox and never blocks waiting for that decision. It then calls `initialize()`, optionally `restore(snapshot)` with a Codec-decoded verified business Snapshot, replays proven committed entries, and marks state ready only then. Failure closes the Snapshot and created StateMachine on their owner and keeps the Group unavailable. Election does not recreate it. On shutdown it stops capture admission, receives all capture terminal completions, closes Snapshots, then invokes `StateMachine.close()` before its owner stops.

## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.stateAgents` | `1` | StateAgent threads per Node |
| `hyperraft.runtime.stateAgent.applyBatchSize` | `64` | Maximum committed entries applied in one bounded batch |
| `hyperraft.runtime.stateAgent.queryBatchSize` | `32` | Maximum safe Queries processed before fairness rotation |
| `hyperraft.runtime.stateAgent.flushPolicy` | `BATCH_END` | Publish state progress/results at a deterministic batch boundary |

One Group is always mutated by exactly one StateAgent at a time.

## Owns

| State / Work | Ownership |
|---|---|
| Application State mutation | Exclusive |
| `appliedIndex` | Exclusive |
| `StateMachine.apply` | Execution owner |
| `StateMachine.query` after read safety | Execution owner |
| exact Snapshot capture point | Exclusive |
| deterministic Runtime output creation/handoff | Execution owner |

## Write Path

```mermaid
sequenceDiagram
    participant RA as ReplicaAgent
    participant SA as StateAgent
    participant SM as StateMachine
    participant ST as Application State
    participant ES as Recoverable Output Source
    participant RTQ as Real-time Notification Queue
    participant AQ as Async Notification Queue
    RA->>SA: Committed Log range
    SA->>SM: apply(Command)
    SM->>ST: mutate authoritative State
    SM-->>SA: normal void return
    SA->>SA: derive one output from frozen Command type/content and original position
    SA->>ES: establish durable or reconstructible output boundary
    ES-->>SA: recovery boundary satisfied
    SA->>SA: advance appliedIndex
    SA-->>RA: State Progress and original LogPosition
    SA->>RTQ: bounded output notification, defer on overflow
    SA->>AQ: bounded output notification, defer on overflow
```

StateAgent never waits for downstream network acknowledgement. If establishing the output recovery boundary requires asynchronous local persistence, it retains ordered pending progress and processes the completion without blocking its thread; it cannot report the affected Apply result before that boundary is satisfied. Notification loss is safe only after the output recovery boundary is established; each Sink can rescan the source from its durable Cursor.

## Read Path

Query uses the same StateMachine instance and owner as Apply.

```mermaid
sequenceDiagram
    participant RA as ReplicaAgent
    participant SA as StateAgent
    participant SM as StateMachine
    participant ST as Application State
    RA->>SA: Safe Query
    SA->>SM: query(Query)
    SM->>ST: read
    ST-->>SM: data
    SM-->>SA: business Result
    SA->>SA: make Result caller-owned before next Apply
    SA-->>RA: QueryResult with Result + observed index
```

## Snapshot and Sink

StateAgent fixes the finalized appliedIndex before invoking `StateMachine.capture()`. Runtime binds the returned business `Snapshot` to separate `SnapshotMetadata` and hands the pair to SnapshotAgent/Codec. SnapshotAgent never reads live private state; StateAgent closes the Snapshot after its last local consumer finishes and before closing the StateMachine. On recovery, Storage verifies the artifact, Codec decodes a business Snapshot, and StateAgent invokes `restore(snapshot)` then closes that Snapshot.

Real-time and Async Sink delivery are handed off after committed application execution. Network delivery is owned by `RealTimeSinkAgent` / `AsyncSinkAgent`; StateAgent does not perform downstream IO.


## Batch Apply / Explicit Flush Boundary

StateAgent may batch already-committed entries to reduce per-entry overhead.

This is analogous to an explicit commit/flush boundary for execution bookkeeping, not a second transaction model.

```mermaid
flowchart LR
    SA["StateAgent"]
    Q[["Committed State Work Queue"]]
    B("Claim bounded committed range")
    P("Precompute reusable batch context")
    A("Apply entries sequentially")
    F("Flush batch-visible progress/results")
    N("Advance appliedIndex")

    Q --> SA --> B --> P --> A --> F --> N
```

Allowed batch optimizations include:

- pre-resolve command handlers/codecs;
- reuse lookup/index cursors;
- reuse result/output buffers;
- aggregate metric updates;
- defer publication of `appliedIndex` until the deterministic batch boundary;
- coalesce bounded downstream handoff records.

Rules:

- only committed LogEntry values may enter the batch;
- entries execute strictly in Log index order;
- batching cannot change the result of executing entries one-by-one;
- no batch spans ownership change or Snapshot capture barrier;
- failure handling identifies the exact failing index;
- produced output order and content must remain deterministic;
- a batch is bounded; no unbounded "transaction" is allowed.

## State Data Structures

Application State is single-writer under StateAgent.

Therefore:

- prefer ordinary `HashMap`, primitive maps, arrays, or application-specific indexes for owner-local State;
- do not use `ConcurrentHashMap` merely because the system is concurrent;
- use `ConcurrentHashMap` only for data that is intentionally accessed concurrently across owners;
- avoid locks inside `StateMachine.apply/query`;
- pre-size maps/indexes where capacity is predictable;
- avoid per-command temporary collections on the Hot Path.

The single-writer model is the primary concurrency optimization.

## Unified resource policy

StateAgent schedules Query only after a valid ReadIndex barrier and asynchronously awaits `appliedIndex`. PendingApply read capacity and overload policy are defined centrally in `12-Queue-Handoff.md`; never block Apply behind a follower/leader read. Values are benchmark-to-validate starting points, not independently tunable promises.

# HyperRaft Correctness

## Raft Safety

- term never decreases;
- one vote per voter per term;
- committed LogEntry is never replaced;
- `commitIndex` never decreases;
- `appliedIndex <= commitIndex`;
- apply is contiguous and strictly ordered;
- membership changes only through the Raft configuration-entry protocol; a stable configuration becomes authoritative at its prescribed commit point;
- Joint Consensus satisfies both required quorums.

## Replication / Commit / Apply Separation

`matchIndex`, `commitIndex`, and `appliedIndex` are different facts.

A Follower may durably store entries beyond `commitIndex` but must not apply them.

Leader advances commit from replication progress only under the Raft current-term commit rule and configured durability contract.

Follower learns commit progress from `leaderCommit` and applies only after local `commitIndex` advances. Under the initial RPO=0 policy, the current Leader's verified matching prefix **and** local durability both bound that advancement even if a higher `leaderCommit` arrives first; an old durable tail cannot satisfy the new Leader's commit ceiling.

## Durability

- Leader self replication progress is counted only after required local durability completes.
- Follower ACK semantics must match the configured durability contract; RPO=0 mode requires durable/fsync acknowledgement.
- stale completion cannot finish a newer generation/transaction.
- pinned ownership remains valid until transfer completes.

## Snapshot

- Runtime metadata binds each business Snapshot to one exact finalized applied position;
- business Snapshot and Runtime logIndex/term/appliedIndex/configuration metadata are one consistent capture;
- a stale published artifact cannot replace newer State;
- only a verified durable artifact plus its manifest is recovery evidence.

## Recovery

```text
Verified published snapshot artifact and Runtime metadata
+ committed local Log suffix
→ recovered local State
→ online Leader catch-up
```

Uncommitted local tail is never applied merely because bytes exist on disk.

## Sink Safety

- Sink consumes only committed execution output.
- Sink never participates in source Raft quorum.
- Sink never mutates source Group authoritative State.
- Real-time delivery and Async delivery use stable `EventPosition`.
- delivery retry is based on Sink Cursor / replayable source, not Leader-only in-memory flags.
- downstream failure must not block StateAgent indefinitely.
- a downstream system that needs to change source State submits a new Command through the normal Raft path.

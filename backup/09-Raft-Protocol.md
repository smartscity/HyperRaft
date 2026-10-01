# HyperRaft Raft Protocol Capabilities

This document defines Raft capabilities and mechanisms. It does not decide Java class structure.

Raft literature's `AppendEntries` / `RequestVote` terms correspond to this design's `Request<Replication>` / `Request<Vote>` and their distinct result bodies. These literature names below are mechanism labels, not additional HyperRaft Java message types.

## Election

Goal: elect one valid Leader for a Group.

Mechanisms include election timeout, PreVote, Vote, term transition, and Replica role transition.

## Heartbeat

Heartbeat maintains Leader authority and propagates term, leadership, commit progress, failure-detection information, and read-safety information.

An empty AppendEntries may carry `leaderCommit` even when there is no new LogEntry.

## Log Replication

Leader may pipeline Log replication while local durability is in progress.

Follower processing:

```text
receive AppendEntries
→ validate prevLogIndex / prevLogTerm
→ resolve only uncommitted conflicting suffix, then append accepted entries
→ satisfy configured local durability requirement
→ ACK matchIndex
```

Receiving or durably storing a LogEntry does not make it committed and does not permit StateMachine apply.

## Replication Progress

Leader tracks per-peer `nextIndex` and `matchIndex`.

`matchIndex` is replication progress. It is not `commitIndex` or `appliedIndex`.

## Commit

Leader advances `commitIndex` only when Raft commit rules and configured durability semantics are satisfied.

For candidate commit index `N`:

```text
quorum matchIndex >= N
AND log[N].term == currentTerm
AND local durability requirements are satisfied
```

Leader self-progress is counted only after its local durability condition is satisfied.

## Commit Propagation to Followers

Leader communicates commit progress using `leaderCommit` in AppendEntries/heartbeat.

Follower processing:

```text
receive leaderCommit
→ after local durability, commitIndex = min(leaderCommit, prefix proven to match this Leader, local lastDurableLogIndex)
→ publish newly committed range to StateAgent
→ StateMachine.apply in strict Log order
→ advance appliedIndex
```

Three progress concepts must remain distinct:

```text
matchIndex   = replicated/durable peer progress
commitIndex  = committed Raft progress
appliedIndex = StateMachine execution progress
```

A Follower may hold Log entries beyond `commitIndex`; those entries are not applied. An old locally durable tail outside the current Leader's verified matching prefix cannot satisfy the commit ceiling. In the initial RPO=0 policy, an AppendEntries or heartbeat carrying `leaderCommit` cannot make a still-pending local append eligible for apply. Reevaluate the pending commit ceiling when StorageAgent reports durability.

## Read — ReadIndex Batching (v1)

Leader-only linearizable `Query` does not append a business LogEntry per read. After satisfying the **current-term committed-entry** prerequisite, the Leader batches only compatible requests received before a **fresh contextual quorum confirmation** for that batch. A simple heartbeat ACK obtained before request arrival is not evidence for a new read.

```text
Query → validate Leader/term/deadline → bounded per-Group ReadBatcher
→ capture commitIndex as readIndex → establish fresh current-term Request<ReadProbe>/Response<ReadConfirmation> quorum barrier (joint: both quorums)
→ async await StateAgent.appliedIndex >= readIndex
→ execute read-only StateMachine.query in StateAgent order → response
```

On leadership/epoch changes, member transition, timeout, or lost quorum, invalidate/reroute the affected batch. StateAgent/ReplicaAgent must **never block** while waiting. In v1, explicit stale follower read is a separate policy; verifiable bounded-staleness requires known progress/freshness evidence. Lease reads and Follower linearizable reads remain later, separately proven optimizations. `flows/03-Read-Flow.md` owns orchestration; `08-thread-model/13-ReadIndex-Batching.md` owns scheduling and proposed tuning.

## Membership transition contract

`GroupMembership` ([field definition](07-Data-Structures/consensus/14-GroupMembership.md)) is the **effective configuration view**, not the whole pending protocol state. Implement and test the configuration-entry activation point, persistence/recovery and in-flight transition rules used by HyperRaft. During active Joint Consensus, both previous and next voter quorums apply for election, commit and ReadIndex; [Members](07-Data-Structures/consensus/15-Members.md) remains one voter/learner set without version or pending operation state. Control Plane `expectedVersion` must be reconciled against authoritative state and cannot force membership via discovery alone.

## Snapshot

Goal: preserve and restore complete recoverable Group state at an exact applied Log position.

```text
Business Snapshot (application state only)
Runtime SnapshotMetadata (snapshotId, logIndex, term, appliedIndex,
                          effective configuration and recovery boundaries)
Storage manifest + encoded chunks (verified published artifact)
```

StateAgent fixes the exact finalized applied capture position before `StateMachine.capture()`. Runtime binds the returned business Snapshot to Raft metadata separately. SnapshotAgent/Codec/Storage own expensive encoding and physical processing; recovery decodes the verified artifact into a business Snapshot before `StateMachine.restore(snapshot)`. All business Snapshots close before `StateMachine.close()`.

## Membership

Goal: safely change Group membership.

Mechanisms include stable configuration, Learner, Joint Consensus, promotion, and removal.

NodeDiscovery resolves NodeId to Endpoint; discovery does not change committed Group Configuration.

## Recovery

```text
Verified published snapshot artifact and Runtime metadata
+ local committed Log suffix
→ local recovered state
→ activate Replica
→ Leader catch-up
→ ready
```

Only committed local suffix is replayed during local recovery.

## Sink Boundary

Sink delivery is not Raft replication.

A source Group first commits and applies its Command. Runtime-derived output from the frozen Command may then be delivered by Real-time or Async Sink.

A Real-time Sink may convert the committed output into a new Command for an independent HyperRaft/JRaft Cluster, such as Account → Matching.

The destination Cluster owns its own Leader, Followers, Log, commitIndex, StateMachine, and State.

## Design Rule

A protocol feature does not automatically become a class.

# HyperRaft Raft Protocol Capabilities

This document defines Raft capabilities and mechanisms. It does not decide Java class structure.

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
→ append entries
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
→ commitIndex = min(leaderCommit, local lastLogIndex)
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

A Follower may hold Log entries beyond `commitIndex`; those entries are not applied.

## Read

Goal: establish a safe Raft read position for a Query without appending a business LogEntry.

Mechanisms include ReadIndex and Lease optimization.

```text
Query
→ establish safe read position
→ wait until appliedIndex reaches that position
→ StateAgent
→ StateMachine.query(State, Query)
→ Response
```

ManagedState is not on the normal Query path.

## Snapshot

Goal: preserve and restore complete recoverable Group state at an exact applied Log position.

```text
Snapshot
├── index
├── term
├── configuration
└── applicationState
```

StateAgent selects the exact applied capture position. ManagedState owns capture/restore lifecycle. SnapshotAgent/Codec/Storage own expensive physical processing.

## Membership

Goal: safely change Group membership.

Mechanisms include stable configuration, Learner, Joint Consensus, promotion, and removal.

NodeDiscovery resolves NodeId to Endpoint; discovery does not change committed Group Configuration.

## Recovery

```text
Verified Snapshot
+ local committed Log suffix
→ local recovered state
→ activate Replica
→ Leader catch-up
→ ready
```

Only committed local suffix is replayed during local recovery.

## Sink Boundary

Sink delivery is not Raft replication.

A source Group first commits and applies its Command. Deterministic `ApplicationEvent` output may then be delivered by Real-time or Async Sink.

A Real-time Sink may convert the committed Event into a new Command for an independent HyperRaft/JRaft Cluster, such as Account → Matching.

The destination Cluster owns its own Leader, Followers, Log, commitIndex, StateMachine, and State.

## Design Rule

A protocol feature does not automatically become a class.

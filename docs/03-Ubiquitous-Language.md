# HyperRaft Ubiquitous Language

One concept, one name. One name, one concept.

## API
- Request: API/Facade input DTO.
- Response: API/Facade output DTO.
- IdempotencyKey: optional Request idempotency identity.

## Application Semantic
- Command: application state-change semantic.
- Query: application state-read semantic.
- StateMachine: application state implementation.
- Snapshot: immutable application state snapshot.

No `CommittedCommand`. Commit is a LogEntry/log-position fact, not a second Command type.

Command/Query common abstraction is not frozen yet.

## Raft Domain
- Cluster: HyperRaft cluster boundary.
- Node: HyperRaft server/process.
- Group: independent logical Raft group.
- Replica: one Group's local replica on one Node.
- Role: Replica role.
- Log: logical Raft log.
- LogEntry: indexed/termed log entry.
- Membership: Group membership.
- Configuration: one membership generation.

No `ConsensusPlan`.
No `ReplicatedEntry` in the current domain baseline; an intermediate replication entity must be justified by data design before introduction.

## Protocol Capability
Election, PreVote, Vote, Heartbeat, Log Replication, Commit, Read, ReadIndex, Lease, Snapshot installation are capabilities/mechanisms, not automatically classes.

## Runtime
ReplicaAgent, StateAgent, StorageAgent, SnapshotAgent.
No Lane/Loop/Processor/Worker synonyms.

## Naming
Types are nouns. Methods express actions.

## Entity vs Behavior

`Replica` and `Log Replication` are deliberately different concepts:

- `Replica` is a Raft domain entity: one Group's local replica on one Node.
- `Log Replication` is a protocol capability: Leader Replica synchronizes LogEntry data to other Replicas.
- `replicate` is behavior, not a domain entity.

Model:

```text
Replica = who participates
Log / LogEntry = what is synchronized
replicate() = behavior
```

Action nouns such as `Replication` do not automatically become domain classes.

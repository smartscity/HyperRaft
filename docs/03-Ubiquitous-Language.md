# HyperRaft Ubiquitous Language

This document is the single source of truth for HyperRaft terminology.

> One concept, one name. One name, one concept.

## API

- `Request`: API / Facade input DTO.
- `Response`: API / Facade output DTO.
- `IdempotencyKey`: optional request identity used for idempotency.

## Application Semantic

- `State`: application business state.
- `Command`: application state-change semantic.
- `Query`: application state-read semantic.
- `StateMachine`: application behavior over State.
- `ManagedState`: HyperRaft-owned lifecycle of application State.
- `Snapshot`: complete recoverable state of a Group at an exact Log position.


## Raft Domain

- `Cluster`: HyperRaft cluster boundary.
- `Node`: one HyperRaft server / process identified by a stable NodeId.
- `Endpoint`: the current network address used to reach a Node, expressed as host and port.
- `NodeDiscovery`: SPI that resolves NodeId to Endpoint.
- `Group`: one independent logical Raft group.
- `Replica`: one Group's local replica on one Node.
- `Log`: the ordered logical Raft log of a Group.
- `LogEntry`: one indexed and termed record in a Log.
- `Membership`: membership relationship of a Group.
- `Configuration`: one generation of Group membership configuration.

`Replica.role` is a value of:

- `LEADER`
- `FOLLOWER`
- `CANDIDATE`
- `LEARNER`


## Protocol Capabilities

The following names describe protocol capabilities or mechanisms:

- Election
- PreVote
- Vote
- Heartbeat
- Log Replication
- Commit
- Read
- ReadIndex
- Lease
- Snapshot Installation

A protocol capability does not automatically imply a Java class.

## Runtime

Runtime execution units use the Aeron-style `Agent` model:

- `ReplicaAgent`
- `StateAgent`
- `StorageAgent`
- `SnapshotAgent`

## Naming

- Class / Interface / Record / Enum names are nouns.
- Methods express actions.
- A capability name becomes a class only when independent ownership, state, lifecycle, invariants, and responsibility justify it.

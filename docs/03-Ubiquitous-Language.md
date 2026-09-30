# HyperRaft Ubiquitous Language

This document is the single source of truth for HyperRaft terminology.

> One concept, one name. One name, one concept.

## API

- `Request`: API / Facade input DTO.
- `Response`: API / Facade output DTO.
- `IdempotencyKey`: optional request identity used for idempotency.

## Application Semantic

- `Command`: application state-change semantic.
- `Query`: application state-read semantic.
- `StateMachine`: application state implementation.
- `Snapshot`: immutable application-state snapshot returned by `StateMachine.capture()`.

## Raft Domain

- `Cluster`: HyperRaft cluster boundary.
- `Node`: one HyperRaft server / process.
- `Group`: one independent logical Raft group.
- `Replica`: one Group's local replica on one Node.
- `Log`: the logical Raft log owned by a Group.
- `LogEntry`: one indexed and termed entry in a Log.
- `Membership`: membership relationship of a Group.
- `Configuration`: one generation of Group membership configuration.

`Replica.role` is a value of:

- `LEADER`
- `FOLLOWER`
- `CANDIDATE`
- `LEARNER`

`Role` is a property of `Replica`, not a standalone domain.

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

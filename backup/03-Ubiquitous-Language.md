# HyperRaft Ubiquitous Language

This document is the single source of truth for HyperRaft terminology.

> One concept, one name. One name, one concept.

## API

- `Request<T>` / `Response<T>`: logical communication envelopes with one Header and a family-specific body; not business results.
- `Header`: bounded routing/correlation identity, never Raft authority by itself.
- `Result<R>`: business read result (`code`, `payload`); a write returns `LogPosition` after its completion contract.
- `RequestStatus` / `RequestException`: certainty and error at a failed SDK attempt.
- `IdempotencyKey`: optional request identity used for idempotency.

## Application Semantic

- `State`: application business state.
- `Command`: application state-change semantic.
- `Query`: application state-read semantic.
- `StateMachine`: application behavior over State.
- `StateMachine`: the sole Group-local business object, owning private state, deterministic Apply/Query, capture/restore and release. StateAgent drives its lifecycle.
- `stateMachineFactory`: `GroupRegistration`'s `Supplier<? extends StateMachine>`; StateAgent obtains one distinct instance per local Group replica.
- `Snapshot`: stable business-state-only value; Runtime `SnapshotMetadata` binds it to the exact Raft recovery position, and Storage publishes encoded chunks plus manifest.


## Raft Domain

- `Cluster`: HyperRaft cluster boundary.
- `Node`: one HyperRaft server / process identified by a stable NodeId.
- `Endpoint`: the current network address used to reach a Node, expressed as host and port.
- `NodeDiscovery`: SPI that resolves NodeId to Endpoint.
- `Group`: one independent logical Raft group.
- `Replica`: one Group's local replica on one Node.
- `Log`: the ordered logical Raft log of a Group.
- `LogEntry`: one indexed and termed record in a Log.
- `GroupMembership`: one effective Stable/Joint rule and its configuration-log index.
- `Members`: one immutable voter/learner set, used by StableMembership or each side of JointMembership.
- `Bytes`: neutral read-only borrowed payload view; physical DirectBuffer ownership stays outside Core.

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

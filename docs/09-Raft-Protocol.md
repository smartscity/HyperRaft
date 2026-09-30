# HyperRaft Raft Protocol Capabilities

This document defines Raft capabilities and mechanisms.

It does not decide Java class structure.

## Election

Goal: elect one valid Leader for a Group.

Mechanisms include:

-   election timeout
-   PreVote
-   Vote
-   term transition
-   Replica role transition

## Heartbeat

Goal:

-   maintain Leader authority;
-   propagate current term and leadership information;
-   propagate commit progress;
-   support failure detection and read-safety mechanisms.

Heartbeat is protocol behavior between Replicas.

## Log Replication

Goal: synchronize new LogEntry data from the Leader Replica to other
Replicas.

``` text
Replica      = protocol participant
Log / LogEntry = replicated data
replicate    = behavior
```

Mechanisms include:

-   append
-   acknowledge
-   conflict detection
-   backtracking
-   follower catch-up
-   pipeline
-   batch

Log Replication is a protocol capability.

## Commit

Goal: advance the committed Log position when Raft quorum rules are
satisfied.

Commit is a protocol state transition over the Log.

## Read

Goal: establish a safe Raft read position for a Query without appending
a business LogEntry.

Mechanisms include:

-   ReadIndex
-   Lease optimization

The read path is:

``` text
Query
  ↓
establish safe read position
  ↓
wait until appliedIndex reaches that position
  ↓
StateAgent
  ↓
StateMachine.query(ManagedState.state(), Query)
  ↓
Response
```

Read owns consistency safety.

ManagedState owns application State.

StateMachine owns application query behavior.

## Snapshot

Goal: preserve and restore the complete recoverable state of a Group at
an exact Log position.

Logical structure:

``` text
Snapshot
├── index
├── term
├── configuration
└── applicationState
```

ManagedState owns application-state capture and restore.

Runtime, Codec, and Storage own physical Snapshot processing.

Processing stages include:

-   capture
-   serialize
-   persist
-   verify
-   install
-   restore

Advanced ManagedState implementations may customize the
application-state representation while preserving the same logical
Snapshot and recovery invariants.

## Membership

Goal: safely change Group membership.

Mechanisms include:

-   stable configuration
-   learner
-   joint consensus
-   promotion
-   removal

### Discovery Boundary

Membership stores stable Node identities.

NodeDiscovery resolves those identities to current Endpoints for
communication.

``` text
Configuration
  └── NodeId[]
         ↓
   NodeDiscovery
         ↓
     Endpoint
```

Discovery changes network location, not membership.

Adding or removing a Node from a Group requires Raft Membership Change.

## Recovery

Goal: recover one legal committed state after restart.

``` text
Recovery Metadata
+ Snapshot
+ Committed Log Suffix
→ Recovered State
```

## Design Rule

A protocol feature does not automatically become a class.

Class design requires ownership, state, lifecycle, invariant, and
responsibility analysis.

# 04.02 hyperraft-core

## Responsibility

Owns stable HyperRaft domain models.

## Initial Structure

```text
core
├── model
├── cluster
├── membership
├── state
├── snapshot
└── sink
```

## Initial Domain Types

```text
ClusterId
NodeId
GroupId
SnapshotId

Cluster
Node
Group
Replica

Membership
MembershipState
Member
MemberRole

StateMachine
ApplicationState

Snapshot

Sink
RealTimeSink
AsyncSink
```

## Boundary

No Agent, Thread, Queue, RingBuffer, Transport implementation, Storage implementation, or Runtime orchestration.

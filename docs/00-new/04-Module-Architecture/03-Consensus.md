# 04.03 hyperraft-consensus

## Responsibility

Owns Raft consensus rules and protocol decisions.

## Package Layout

```text
io.hyperraft.consensus
├── election
│   ├── Vote
│   ├── VoteResult
│   ├── VoteDecision
│   ├── ElectionState
│   └── ElectionPolicy
│
├── leadership
│   ├── LeadershipState
│   └── LeadershipDecision
│
├── commit
│   ├── CommitDecision
│   └── Quorum
│
├── membership
│   ├── MembershipChange
│   ├── MembershipChangeType
│   ├── MembershipTransition
│   ├── MembershipTransitionValidator
│   └── JointQuorum
│
└── read
    ├── ReadBarrier
    └── ReadDecision
```

## Boundary

Does not contain:

```text
Request / Response envelope
Transport implementation
Network I/O
WAL / fsync
StateMachine execution
Snapshot storage
Sink delivery
Runtime orchestration
Thread / Queue
```

Shared protocol envelopes remain in:

```text
io.hyperraft.core.protocol
├── Request
├── Response
├── MessageHeader
└── ResponseStatus
```

Example:

```text
Request<Vote>
Response<VoteResult>
```

## Dependencies

```text
hyperraft-consensus
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```
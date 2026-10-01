# 04.03 hyperraft-consensus

## Responsibility

Owns Raft consensus rules and protocol decisions.

## Package Layout

```text
io.hyperraft.consensus
├── election
│   ├── ElectionState
│   ├── VoteDecision
│   └── VoteResult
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
Transport implementation
Network I/O
WAL / fsync
StateMachine execution
Snapshot storage
Sink delivery
Runtime Agent
Thread / Queue
```

`Membership`, `Member`, `MembershipState`, and `MemberRole` remain in `hyperraft-core`.

## Dependencies

```text

hyperraft-consensus
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```
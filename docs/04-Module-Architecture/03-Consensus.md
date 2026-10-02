# 04.03 hyperraft-consensus

## Responsibility

Owns Raft consensus rules and protocol decisions.

## Package Layout

```text
io.hyperraft.consensus
├── election
│   ├── Vote
│   ├── VoteResult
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
│   ├── MembershipTransition
│   ├── MembershipTransitionValidator
│   └── JointQuorum
│
└── read
    ├── ReadIndexPolicy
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

The wire-facing `VoteResult` contains only the responder's current term and a granted flag. Rejection details remain internal to `ElectionPolicy` and are not a protocol type.

Membership protocol rules consume current state from `io.hyperraft.core.membership.model` and change requests from `io.hyperraft.core.membership.command`; Consensus does not redefine either.

## Dependencies

```text
hyperraft-consensus
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability
```

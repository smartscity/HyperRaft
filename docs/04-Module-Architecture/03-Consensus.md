# 04.03 hyperraft-consensus

## Responsibility

Owns infrastructure-free Raft election and commit decisions. Core owns the
input/output values and effective membership quorum rule; Runtime owns one
Replica's mutable term, vote, role, scheduling, and persistence.

Current packages are `io.hyperraft.consensus.election` (`Vote`, `VoteResult`,
`VotePhase`, `ElectionState`, `ElectionPolicy`), `.leadership`
(`ReplicaRole`), and `.commit` (`Quorum`). No Consensus package performs
network I/O, WAL/fsync, Snapshot storage, StateMachine callbacks, or thread
scheduling. There is no current `consensus.read` package or public
`Request<Vote>` envelope here; ReadIndex coordination belongs to Runtime and
wire framing belongs to Transport.

The only direct HyperRaft project dependency is Core. Consensus does not
import Observability; Runtime observes decisions through typed facets. The
[Package Map](13-Package-Map.md) owns the canonical dependency direction.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

Election and commit consume the effective `GroupMembership` from Core. The
Stable and Joint majority rules belong to its `MembershipConfiguration` domain
objects; Consensus delegates quorum evaluation and never keeps a parallel
membership state. Runtime owns the log-backed effective configuration and the
transient Leader membership-change operation. This phase does not add a
Consensus membership-transition package.

## Dependencies

```text
hyperraft-consensus
├── hyperraft-core
└── hyperraft-tools
```

</details>

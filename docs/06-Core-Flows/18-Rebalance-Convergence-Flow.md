# Rebalance Convergence Flow

This flow describes ordering only. The [Rebalance design](../05-Code-Level-Design/12-Control-Plane/03-Rebalance.md)
owns its object model; the [Membership flow](11-Membership-Change-Flow.md)
owns Joint Consensus semantics.

```mermaid
sequenceDiagram
    participant P as Placement Planner
    participant E as Rebalance Executor
    participant C as ControlClient
    participant N as Server Admin Router
    participant R as Raft Membership / Replication
    participant L as Replica Lifecycle
    P-->>E: immutable GroupPlacementTarget
    loop one action, then reobserve
        E->>C: observe every known Node
        C->>N: Observe(Group)
        N-->>E: actual Membership, Leader, replicas, match indices
        alt target Replica absent
            E->>L: ensureReplica(target, current Learner seed)
        else target absent from Membership
            E->>R: addLearner(target)
        else Learner behind barrier
            E->>C: reobserve Leader progress
        else Voter replacement ready
            E->>R: replaceVoter(source, target)
            Note over R: existing Joint to Stable transition
        else current Leader must leave
            E->>R: transferLeadership(retained Voter)
        else former Replica outside stable Membership
            E->>R: confirmRemoval via quorum ReadIndex
            E->>L: destroyReplica(former, confirmation)
        end
    end
    E-->>P: stable Membership and hosted set equal target
```

Every operation response, timeout, retry, executor restart, or Leader change
returns to a new observation. The Executor stores no step counter as a Raft
authority. It does not generate alternate placements. A lost or unavailable
Node response blocks final verification. Source cleanup occurs only after
stable removal; the former source might not have received that final log entry,
so the current Leader confirms removal with ReadIndex before the lifecycle
owner tombstones local hosting.

One shared bounded Control Client endpoint routes commands; Server Admin work
and Rebalance Group workers each have separate fixed bounds. Neither creates
a thread per Group. The internal Admin endpoint requires a trusted deployment
boundary because its removal confirmation is not a cryptographic certificate.


## R3-S2 boundary — behavior approved, S2.2 contracts IN_REVIEW

Before the existing one-action convergence loop, create a fixed preview,
show its before/after effect, then accept execution only for its exact plan
identity/digest and valid preconditions. The operation claims that plan;
reobservation can change the next safe action, never the desired target.
Normal observations and attributable progress can change the next safe action.
Conflicting external dependencies stop new mutations; they do not replace the
target or roll back completed changes. Any required transfer must finish before
the membership action that removes or demotes the current Leader.
After restart, inspect the accepted intent and unresolved commands first;
only explicit recovery can open a new bounded attempt, never blind replay.
Preview expiry gates first admission; admitted work uses its own attempt deadline.
The [Rebalance owner](../05-Code-Level-Design/12-Control-Plane/03-Rebalance.md)
defines the contract, and [operation budgets](../05-Code-Level-Design/12-Control-Plane/12-Operation-Budgets.md)
define retry/deadline/recovery limits. These additions are not implemented.

S2.2 details remain with their owning contracts: persist the accepted intent
and current Group guard before preparing a remote step; persist its send intent
before Start; the remote owner rechecks versions and consumes the ticket once.
After uncertainty, inspect or retire the original ticket, settle accepted effects,
then record proof and release the guard atomically. Historical outcome may remain
unknown while future execution is safely fenced; close and preview remaining work
when progress cannot be attributed. See the
[Control durability contract](../05-Code-Level-Design/12-Control-Plane/20-Rebalance-Plan-Persistence.md)
and [server step contract](../05-Code-Level-Design/08-Runtime/08-Governed-Rebalance-Steps.md).

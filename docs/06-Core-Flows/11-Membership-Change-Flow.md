# Membership Change Flow

`MembershipChange` comes from `io.hyperraft.core.membership.command`; current `Membership` state comes from `io.hyperraft.core.membership.model`. Consensus owns the transition rules.

## Goal

Validate `STABLE -> JOINT -> STABLE`.

```mermaid
stateDiagram-v2
    [*] --> STABLE
    STABLE --> JOINT: MembershipChange validated
    JOINT --> STABLE: final configuration committed
```

```mermaid
sequenceDiagram
    participant CC as ControlClient
    participant G as Leader GroupRuntime
    participant V as MembershipTransitionValidator
    participant MT as MembershipTransition
    participant RP as Replication
    participant JQ as JointQuorum

    CC->>G: MembershipChange
    G->>V: validate(current, change)
    G->>MT: toJoint(...)
    MT-->>G: JOINT Membership
    G->>RP: replicate joint config
    G->>JQ: verify current + next quorum
    JQ-->>G: reached
    G->>MT: toStable(...)
    MT-->>G: STABLE Membership
    G->>RP: replicate final config
```

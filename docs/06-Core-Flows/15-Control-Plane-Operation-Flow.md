# Control Plane Operation Flow

## Goal

Validate operational management through `HyperRaftClient`.

```mermaid
sequenceDiagram
    participant U as Dashboard / CLI
    participant A as AdminApi
    participant M as Management
    participant C as HyperRaftClient
    participant CC as ControlClient
    participant S as HyperRaftServer

    U->>A: operation
    A->>M: management request
    M->>C: use client
    C->>CC: control()
    CC->>S: Request<T>
    S-->>CC: Response<T>
    CC-->>M: result
    M-->>A: result
    A-->>U: result
```

## Cover

```text
Cluster / Node / Group management
Membership change
Leadership transfer
Snapshot operation
Diagnostics
```

Existing `ClusterManagement` supplies Cluster topology and `GroupManagement` computes desired Group-to-Cluster and Replica-Node placement. Reconciliation compares it with effective `GroupMembership` and requests `MembershipChange` through Joint Consensus. Desired changes do not overwrite recovered Membership or move live Replicas by themselves; cross-Cluster migration remains a separate reviewed workflow.

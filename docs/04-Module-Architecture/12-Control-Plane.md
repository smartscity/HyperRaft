# 04.12 hyperraft-control-plane

## Responsibility

Owns pure desired Placement calculation, bounded reconciliation of that
immutable target with observed Raft and Replica state, and the optional
management process with versioned Admin API, authorization, operation
tracking, and thin CLI/Dashboard clients. Control operation state is not
Raft state. Automatic scheduling remains outside the current phase.

The unimplemented [S1.2 transfer proposal](../05-Code-Level-Design/12-Control-Plane/17-Leadership-Transfer-Operations.md)
adds cohesive operation/journal owners inside the existing Control module.
They own persisted send intent and unresolved administrative exclusion; Runtime
owns ticket consumption/retirement, and existing Election/ReadIndex owners
own votes and quorum proof. No new module, external catalog dependency or
per-Group executor is proposed. The generic OperationCoordinator must not
accumulate transfer state or release an unresolved transfer guard in `finally`.

The unimplemented [S2.1 Rebalance proposal](../05-Code-Level-Design/12-Control-Plane/03-Rebalance.md)
keeps PreparedRebalancePlan, RebalancePlanStore, RebalancePreconditions and
RebalanceExecutionIntent in Control. Immutable plans bind reviewed scope and
effects; a bounded store owns admission identity; a policy compares dependencies;
the execution intent owns command evidence and unresolved exclusion. They delegate
to the existing Planner/Executor and Client Admin owners, not a new workflow engine.
S2 uses one Control metadata owner without catalog or external etcd dependencies;
multi-instance HA remains deferred. S2.1 behavior is approved, implementation is not.
The [S2.2 durable intent proposal](../05-Code-Level-Design/12-Control-Plane/20-Rebalance-Plan-Persistence.md)
defines atomic publication and restart; GroupGovernanceAdmission rebuilds the
union of unresolved S1/S2 intent and delegates durable state to its capability owner.
[Governed step owners](../05-Code-Level-Design/08-Runtime/08-Governed-Rebalance-Steps.md)
live in Runtime (membership) and Server (hosting), with immutable ticket/evidence
values in Core, encoding in Transport, and hosting revision publication in Storage.
They consume one command under existing serial owners and delegate Raft behavior;
no generic workflow engine, new module, per-Group pool or Control algorithm enters
Consensus. S2 does not add operation tracking to Raft configuration logs/Snapshots.
All concrete S2.2 formats and protocols remain IN_REVIEW, not cache guarantees.

## Package Layout

```text
io.hyperraft.control
├── placement
│   ├── PlacementPlanner
│   ├── PlacementInput
│   ├── GroupPlacementTarget
│   └── PlacementPlan
│
├── rebalance
│   ├── RebalancePlanner
│   ├── RebalanceAction
│   ├── RebalanceExecutor
│   ├── RebalanceAdministration
│   └── RebalanceClientAdministration
│
├── security
│   ├── ControlPrincipal
│   ├── Permission
│   └── AuthorizationPolicy
│
├── operation
│   ├── ControlOperation
│   └── OperationRegistry
│
├── api
│   ├── AdminApiHandler / AdminApiViews
│   ├── ControlHttpsServer / ControlProcess
│   └── AdminAuthenticator
│
├── cli
│   └── HyperRaftCli
│
├── cluster
│   ├── ControlInventory
│   ├── PlacementControl
│   └── RebalanceControl
│
├── node
│   ├── NodeDrainControl
│   └── FileNodeIntentStore
│
├── group
│   ├── GroupControl
│   ├── SnapshotControl
│   └── ClientGroupAdministration
│
└── file
    └── AtomicControlFile
```

## Boundary

Does not access Server internals directly.

All Server operations go through `hyperraft-client`.

The Admin API adapter may depend on JDK HTTP/TLS and JSON libraries; the
Control domain/application packages do not. Authentication converts an
external credential into a Principal at that adapter boundary. Authorization
is centralized and defaults to deny. The process uses one shared bounded
Control worker lane and never creates a worker per Group. CLI and Dashboard
call only the versioned HTTPS Admin API. A Control process crash does not
affect the Raft data plane.

The Placement package does not depend on Client, Discovery, Runtime,
Server, Aeron, or a Rebalance Executor. It receives immutable Node and Group
views from its caller and returns desired state without I/O, threads, or
Membership mutation. The Rebalance adapter uses the bounded Client control
endpoint to query every configured Node and route one action at a time. A
missing Node response prevents convergence from being declared. Admin RPC is
an internal trusted-cluster surface; deployment must restrict its access.

The standalone `hyperraft-control-app` module owns deployment JSON, Aeron
client construction, TLS keystore loading, environment credential lookup,
and process shutdown. It depends inward on this module; no dependency returns
to the app. The CLI and Dashboard remain HTTP clients of the same API.

Control Plane does not reimplement:

```text
Routing
Retry
Leader discovery
Transport
Protocol codec
Connection handling
```

## Dependencies

```text
hyperraft-control-plane
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-client
└── hyperraft-transport (typed Admin commands and observations)
```

`hyperraft-client` owns routed control requests; the pure Planner itself
remains independent of Client.

Membership management delegates through the Client Admin command boundary;
it does not import Consensus or execute Joint Consensus transitions. See
[Management MVP](../05-Code-Level-Design/12-Control-Plane/04-Management-MVP.md)
for operation and security ownership.

The current `PlacementPlanner` computes only Replica-Node targets within one
Cluster using the [placement policy](../03-Configuration/04-Group-Placement.md).
Group-to-Cluster assignment remains the documented sorted complete-Group rule.
Desired-state persistence, automatic scheduling, cross-Cluster migration, and
Leader balance require their own reviewed contracts. Desired reassignment
cannot replace persisted Membership.

The current `ClientRouter` has bounded per-Group Leader hints within its
configured Cluster and bootstrap topology. It has no authoritative
Group-to-Cluster catalog or cross-Cluster migration router. Desired Placement
is not a Client routing authority; the receiving Server validates the request
Cluster and actual Group state. Cross-Cluster Group movement requires a
separate reviewed protocol and Client routing design.


## Proposed lifecycle and DR ownership — R3 IN_REVIEW, deferred

The [lifecycle design](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md)
is documentation only. It withdraws the external etcd adapter and source-retirement migration proposal.

| Proposed owner | Responsibility |
| --- | --- |
| Core identity/catalog/replication values | Authority, business Group, local instance, ownerEpoch, immutable catalog values/cursors and typed invariants; no infrastructure; Control execution plans stay in Control |
| Control plan/bootstrap/switchover | Fixed-plan admission, bounded operation intent and evidence/recovery orchestration through Client Admin |
| Server system catalog and bootstrap assembly | Built-in catalog StateMachine and explicit static seed bootstrap; local identity/capability checks; no recursive catalog startup |
| Runtime write authority and import/export owners | Freeze/Activate, committed stream boundaries and ordered import/cursor application; separate cohesive owners, not new fields in a general Runtime |
| Storage | Versioned instance/gate/cursor recovery, snapshots, staged baseline, bounded log/payload pins; no catalog network client |
| Transport adapters | Authenticated bounded catalog/control/DR traffic; separate cross-instance stream from local Raft messages |
| Client routing | Instance/epoch route cache, refresh coalescing and outcome-aware bounded retries |

R3 [topology/protection values](../02-Domain-Model/06-Topology-And-Protection.md)
belong to infrastructure-free Core; Control owns immutable inventory/policy
inputs and placement assessment. Discovery supplies topology snapshots, not
effective membership. Consensus retains quorum/election authority; any future
additional synchronous commit predicate requires its own reviewed contract,
not a Control-side delayed HTTP reply. Runtime owns the distinct cross-instance
visibility/serving boundary, Storage its recoverable evidence, and MGT only
projections. No new module, per-Group thread or RegionManager is introduced.
The [three-zone subset](../03-Configuration/13-Topology-And-Protection.md)
uses startup inventory and the existing S2 policy version. Live policy
installation and cross-instance protocols remain deferred.

The catalog runs as a system Raft Group using existing Runtime/Storage; it is
not Control multi-instance HA. Its metadata Cluster and fault domains must be
explicitly deployed and reviewed. A/B business groups never share voters.
Server does not import Client to query the catalog; a restricted Transport
adapter at Server composition supplies typed validation results outside the
protocol hot path. Control never imports Runtime/Server to move bytes.
The [Package Map](13-Package-Map.md) owns proposed dependency placement.
Discovery stays topology-only; business apply receives ordinary business commands.
No module, dependency, thread or API is added in this documentation task.

## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.12 hyperraft-control-plane

## Responsibility

Owns pure desired Placement calculation, bounded reconciliation of that
immutable target with observed Raft and Replica state, and the optional
management process with versioned Admin API, authorization, operation
tracking, and thin CLI/Dashboard clients. Control operation state is not
Raft state. Automatic scheduling remains outside the current phase.

## Package Layout

```text
io.hyperraft.control
├── placement
│   ├── PlacementPlanner
│   ├── PlacementInput
│   ├── GroupPlacementTarget
│   └── PlacementPlan
│
├── rebalance
│   ├── RebalancePlanner
│   ├── RebalanceAction
│   ├── RebalanceExecutor
│   ├── RebalanceAdministration
│   └── RebalanceClientAdministration
│
├── security
│   ├── ControlPrincipal
│   ├── Permission
│   └── AuthorizationPolicy
│
├── operation
│   ├── ControlOperation
│   └── OperationRegistry
│
├── api
│   ├── AdminApiHandler / AdminApiViews
│   ├── ControlHttpsServer / ControlProcess
│   └── AdminAuthenticator
│
├── cli
│   └── HyperRaftCli
│
├── cluster
│   ├── ControlInventory
│   ├── PlacementControl
│   └── RebalanceControl
│
├── node
│   ├── NodeDrainControl
│   └── FileNodeIntentStore
│
├── group
│   ├── GroupControl
│   ├── SnapshotControl
│   └── ClientGroupAdministration
│
└── file
    └── AtomicControlFile
```

## Boundary

Does not access Server internals directly.

All Server operations go through `hyperraft-client`.

The Admin API adapter may depend on JDK HTTP/TLS and JSON libraries; the
Control domain/application packages do not. Authentication converts an
external credential into a Principal at that adapter boundary. Authorization
is centralized and defaults to deny. The process uses one shared bounded
Control worker lane and never creates a worker per Group. CLI and Dashboard
call only the versioned HTTPS Admin API. A Control process crash does not
affect the Raft data plane.

The Placement package does not depend on Client, Discovery, Runtime,
Server, Aeron, or a Rebalance Executor. It receives immutable Node and Group
views from its caller and returns desired state without I/O, threads, or
Membership mutation. The Rebalance adapter uses the bounded Client control
endpoint to query every configured Node and route one action at a time. A
missing Node response prevents convergence from being declared. Admin RPC is
an internal trusted-cluster surface; deployment must restrict its access.

The standalone `hyperraft-control-app` module owns deployment JSON, Aeron
client construction, TLS keystore loading, environment credential lookup,
and process shutdown. It depends inward on this module; no dependency returns
to the app. The CLI and Dashboard remain HTTP clients of the same API.

Control Plane does not reimplement:

```text
Routing
Retry
Leader discovery
Transport
Protocol codec
Connection handling
```

## Dependencies

```text
hyperraft-control-plane
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-client
└── hyperraft-transport (typed Admin commands and observations)
```

`hyperraft-client` owns routed control requests; the pure Planner itself
remains independent of Client.

Membership management delegates through the Client Admin command boundary;
it does not import Consensus or execute Joint Consensus transitions. See
[Management MVP](../05-Code-Level-Design/12-Control-Plane/04-Management-MVP.md)
for operation and security ownership.

The current `PlacementPlanner` computes only Replica-Node targets within one
Cluster using the [placement policy](../03-Configuration/04-Group-Placement.md).
Group-to-Cluster assignment remains the documented sorted complete-Group rule.
Desired-state persistence, automatic scheduling, cross-Cluster migration, and
Leader balance require their own reviewed contracts. Desired reassignment
cannot replace persisted Membership.

For multi-Cluster Client requests, the internal `ClientRouter` must track the Group's observed current `ClusterId` and Replica targets separately from Discovery's static Registry topology. Current assignment is based on effective Group state, never uncommitted desired Placement; the receiving Server still validates `MessageHeader.clusterId`. The Control Plane's desired-placement calculation is not a Client routing authority.

</details>

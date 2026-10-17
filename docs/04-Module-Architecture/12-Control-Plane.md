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

The current `ClientRouter` has bounded per-Group Leader hints within its
configured Cluster and bootstrap topology. It has no authoritative
Group-to-Cluster catalog or cross-Cluster migration router. Desired Placement
is not a Client routing authority; the receiving Server validates the request
Cluster and actual Group state. Cross-Cluster Group movement requires a
separate reviewed protocol and Client routing design.


## Proposed lifecycle ownership — NEEDS_REVIEW

The [2026-10-18 lifecycle design](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md)
is design-only. The following boundaries are proposals, not current module
capabilities or permission to change dependencies:

| Proposed owner | Responsibility |
| --- | --- |
| Core `catalog` / `identity` values and ports | Shared authority, generation, immutable catalog records and typed transitions; no etcd/HTTP/ControlOperation types |
| Control `bootstrap` and `migration` | Separate operation state machines coordinating catalog decisions and Client Admin; never business state, election or storage bytes |
| Server `bootstrap` / generation admission | Node lifecycle preparation, admission fencing and assembly; actual local durable records belong to Storage |
| Runtime `handoff` | Protocol-serialized seal and State-stripe barrier collaboration; no catalog I/O or external service dependency |
| Storage generation / migration image owners | Durable startup/retirement fences and isolated genesis/image publication, separate from deletable replica payload |
| Client `routing` | Bounded authority/generation route cache, generation-scoped Leader hints and existing outcome-aware retries |
| Proposed `hyperraft-catalog-etcd` adapter | Shared external catalog technology implementation; injected at composition roots, not imported by domain owners |

The adapter is justified because Control, Server startup and Client routing
need the same catalog semantics without depending on each other or expanding
Discovery's topology-only Registry. The [Package Map](13-Package-Map.md)
owns its proposed dependency edges. No new Gradle module is created by this
documentation change. Discovery retains its existing contract; Raft retains
Membership/election authority. Control remains single-instance with no automatic
failover. The external catalog does not grant cross-Cluster quorum semantics.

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

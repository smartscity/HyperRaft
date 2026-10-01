# HyperRaft Control Plane Design

This document is the single Source of Truth for HyperRaft Control Plane architecture.

The Control Plane is the HyperRaft management plane.

It provides Dashboard, Admin API, CLI backend, operational workflows, release management, cluster management, diagnostics, and observability views.

The Control Plane does not participate in the Raft Data Plane Hot Path and does not depend on `hyperraft-runtime` internals.

## 1. Architecture

```mermaid
flowchart LR
    DASH["Dashboard"]
    CLI["HyperRaft CLI"]

    subgraph CP["hyperraft-control Process"]
        ADMIN["Admin API<br/>Spring MVC"]
        SERVICE["Control Service"]
        AUTH["Authorization<br/>Principal → Role → Permission"]
        CLIENT["hyperraft-client<br/>Control API"]

        ADMIN -->|"Java API"| SERVICE
        SERVICE --> AUTH
        AUTH -->|"Authorized Operation"| CLIENT
    end

    subgraph CL["HyperRaft Cluster"]
        A["Node A"]
        B["Node B"]
        C["Node C"]
    end

    DASH -->|"HTTPS / REST"| ADMIN
    CLI -->|"HTTPS / REST"| ADMIN

    CLIENT -->|"Aeron UDP<br/>Client Protocol"| A
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| B
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| C
```

The complete management path is:

```text
Dashboard / CLI
→ HTTPS / REST
→ Admin API
→ Control Service
→ Authorization
→ hyperraft-client Control API
→ Aeron UDP Client Protocol
→ HyperRaft Cluster
```

## 2. Design Principles

- Control Plane and Data Plane are separate responsibilities.
- Control Plane never accesses `hyperraft-runtime` internal objects directly.
- All cluster operations use the public `hyperraft-client` Control API.
- Business API and Control API share Client infrastructure but expose different capabilities.
- Possessing `hyperraft-client` does not grant management authority.
- Management authority is determined by authenticated identity and permissions.
- Spring MVC is limited to the external Admin API layer.
- Controller contains no Raft, Placement, Membership, Routing, Release, or Storage logic.
- Control workflows orchestrate existing HyperRaft capabilities rather than duplicating Raft protocol logic.

## 3. Spring MVC Layering

The Control Plane follows a Spring MVC style layering model.

```mermaid
flowchart TB
    WEB["Dashboard / CLI"]
    CTRL["Controller<br/>Spring MVC"]
    SERVICE["Control Service"]
    AUTH["Authorization"]
    DOMAIN["Control Domain Capability"]
    CLIENT["hyperraft-client<br/>Control API"]
    CLUSTER["HyperRaft Cluster"]

    WEB -->|"HTTPS / REST"| CTRL
    CTRL -->|"DTO / Java API"| SERVICE
    SERVICE --> AUTH
    AUTH --> DOMAIN
    DOMAIN --> CLIENT
    CLIENT -->|"Aeron UDP"| CLUSTER
```

### Controller

Controller is the external HTTP adapter.

Responsibilities:

| Responsibility | Description |
|---|---|
| Request Mapping | Map HTTP request to Admin DTO |
| Validation | Validate external request shape |
| Authentication Hook | Obtain authenticated Principal |
| Service Invocation | Invoke Control Service |
| Response Mapping | Map application result to HTTP response |
| Error Mapping | Convert management errors to stable HTTP errors |

Controller does not contain management business logic.

### Control Service

Control Service orchestrates one management use case.

Examples:

```text
transferLeadership(...)
addLearner(...)
promoteLearner(...)
removeLearner(...)
addVoter(...)
removeVoter(...)
triggerSnapshot(...)
drainNode(...)
publishRouting(...)
releaseVersion(...)
```

Control Service:

- validates use-case preconditions;
- invokes authorization;
- coordinates Control Domain capabilities;
- calls `hyperraft-client` Control API;
- records operation state where required;
- returns a stable application result.

### Authorization

Authorization decides whether the authenticated Principal may execute the requested management operation.

```text
Principal
→ Role
→ Permission
→ Operation
```

Role groups permissions.

Permission authorizes a concrete capability.

Authorization is independent from Raft Role such as `LEADER`, `FOLLOWER`, `CANDIDATE`, or `LEARNER`.

## 4. Control Capabilities

```mermaid
flowchart TB
    SERVICE["Control Service"]

    SERVICE --> CLUSTER["Cluster Management"]
    SERVICE --> NODE["Node Management"]
    SERVICE --> GROUP["Group Management"]
    SERVICE --> MEMBER["Membership Management"]
    SERVICE --> LEADER["Leadership Management"]
    SERVICE --> RELEASE["Release Management"]
    SERVICE --> ROUTING["Routing Management"]
    SERVICE --> SNAP["Snapshot Management"]
    SERVICE --> DIAG["Diagnostics"]
    SERVICE --> OBS["Observability View"]

    CLUSTER --> CLIENT["hyperraft-client Control API"]
    NODE --> CLIENT
    GROUP --> CLIENT
    MEMBER --> CLIENT
    LEADER --> CLIENT
    RELEASE --> CLIENT
    ROUTING --> CLIENT
    SNAP --> CLIENT
    DIAG --> CLIENT
```

These boxes represent Control Plane capability domains, not separate runtime services.

## 5. Dashboard

Dashboard is the visual management interface of HyperRaft.

Initial capability areas include:

| Area | Examples |
|---|---|
| Cluster | Cluster status / topology |
| Node | Node status / health / load |
| Group | Group / Replica / Leader state |
| Membership | voters / learners / configuration |
| Leadership | current Leader / transfer leadership |
| Release | version / rollout / release status |
| Routing | routing version / topology |
| Snapshot | status / trigger / history |
| Diagnostics | runtime / storage / recovery inspection |
| Observability | metrics / latency / lag / backpressure |

Dashboard communicates only with Admin API.

Dashboard does not communicate directly with HyperRaft Nodes.

## 6. CLI

HyperRaft CLI is another client of Admin API.

```mermaid
flowchart LR
    CLI["HyperRaft CLI"]
    API["Admin API"]
    SERVICE["Control Service"]
    CLIENT["hyperraft-client Control API"]
    CLUSTER["HyperRaft Cluster"]

    CLI -->|"HTTPS / REST"| API
    API --> SERVICE
    SERVICE --> CLIENT
    CLIENT -->|"Aeron UDP<br/>Client Protocol"| CLUSTER
```

CLI and Dashboard use the same management semantics.

CLI does not bypass `hyperraft-control` to mutate HyperRaft Runtime directly.

## 7. HyperRaft Client Control API

`hyperraft-client` is one SDK with separate Business API and Control API capability surfaces.

Control Plane uses only the Control API for management operations.

```text
hyperraft-client
├── Business API
│   ├── submit(Command)
│   └── query(Query)
│
└── Control API
    ├── inspect
    ├── leadership
    ├── membership
    ├── snapshot
    ├── routing
    ├── release
    └── operational management
```

The exact Java API is frozen in Client API design.

This document freezes the capability boundary, not method signatures.

## 8. Cluster Management

Cluster Management provides cluster-level management views and operations.

Examples:

- inspect Cluster;
- inspect topology;
- inspect Node inventory;
- inspect Group distribution;
- inspect Cluster health.

Cluster Management does not duplicate Placement or Raft protocol state.

## 9. Node Management

Node Management operates on a Node through the public Control API.

Examples:

- inspect Node;
- inspect Node health;
- inspect hosted Replicas;
- drain Node;
- prepare Node for maintenance.

A Node operation that requires changing Group membership must eventually execute through the Raft membership protocol.

A Control Plane operation cannot directly rewrite Group Configuration.

## 10. Group Management

Group Management provides Group lifecycle and inspection.

Examples:

- create Group;
- inspect Group;
- inspect Replicas;
- inspect Leader;
- inspect commit/applied progress;
- inspect Configuration.

The exact Group creation/bootstrap protocol is owned by the corresponding protocol/flow design.

## 11. Membership Management

Membership Management orchestrates:

- add voter;
- remove voter;
- add Learner;
- promote Learner;
- remove Learner.

```mermaid
sequenceDiagram
    participant UI as Dashboard / CLI
    participant CP as hyperraft-control
    participant HC as hyperraft-client Control API
    participant L as Group Leader
    participant R as Raft Membership Protocol

    UI->>CP: Membership operation
    CP->>CP: Authorize
    CP->>HC: Control request
    HC->>L: Route to Group Leader
    L->>R: Membership Change
    R-->>L: New committed Configuration
    L-->>HC: Result
    HC-->>CP: Result
    CP-->>UI: Operation result
```

The committed Raft Configuration is authoritative.

## 12. Leadership Management

Leadership Management provides controlled leadership operations.

Primary operation:

```text
transferLeadership(GroupId, targetNodeId)
```

The Control Plane requests leadership transfer.

The Raft protocol decides and executes the valid transition.

Control Plane never directly changes `Replica.role`.

## 13. Release Management

Release Management manages HyperRaft software rollout and desired release state.

Examples:

- inspect Node version;
- define desired version;
- rollout by batch;
- pause rollout;
- resume rollout;
- observe rollout status.

Release Management is an operational Control Plane capability.

It must not be mixed with Raft Log or application StateMachine semantics.

Detailed rollout strategy is designed separately before implementation.

## 14. Routing Management

Routing Management owns management-side routing views and publication.

Examples:

- inspect routing version;
- inspect Group → Leader view;
- publish routing generation;
- inspect stale routing.

Runtime request routing remains a `hyperraft-client` responsibility.

Control Plane manages routing information; it does not become the Data Plane router.

## 15. Snapshot Management

Snapshot Management provides operational visibility and commands.

Examples:

- inspect Snapshot status;
- trigger Snapshot;
- inspect last successful Snapshot;
- inspect Snapshot size/time;
- inspect recovery point.

Snapshot execution remains owned by StateAgent-driven StateMachine capture, SnapshotAgent encoding and StorageAgent persistence.

Control Plane only requests and observes the operation through Control API.

## 16. Diagnostics

Diagnostics provide read-oriented operational inspection.

Examples:

- inspect Replica state;
- inspect Log metadata;
- inspect Snapshot metadata;
- inspect Storage health;
- inspect queue/backpressure status;
- inspect recovery status;
- inspect NodeDiscovery state.

Destructive recovery tooling requires separate design and authorization.

## 17. Observability View

Control Plane may present HyperRaft observability data in Dashboard.

```text
HyperRaft Metrics
→ Prometheus
→ Control Plane / Grafana
→ Dashboard
```

Metric definitions remain owned by `../12-Observability.md`.

Control Plane does not redefine metric semantics.

## 18. Operation State

Long-running management operations may require explicit operation state.

Typical lifecycle:

```text
PENDING
→ RUNNING
→ SUCCEEDED

or

PENDING
→ RUNNING
→ FAILED
```

Examples include:

- release rollout;
- Node drain;
- large membership migration;
- Snapshot operation.

Operation-state persistence belongs to Control Plane storage, not Raft Log storage.

## 19. Authorization Model

Authorization is permission-based.

Illustrative model:

| Permission | Example Capability |
|---|---|
| `cluster.read` | Inspect Cluster |
| `node.read` | Inspect Node |
| `node.drain` | Drain Node |
| `group.read` | Inspect Group |
| `membership.change` | Change voters / learners |
| `leadership.transfer` | Transfer Leader |
| `snapshot.trigger` | Trigger Snapshot |
| `routing.manage` | Publish routing |
| `release.manage` | Manage rollout |
| `diagnostics.read` | Inspect diagnostics |

Roles group these permissions.

The exact role catalog is deployment policy and is not frozen by this document.

## 20. Dependency Boundary

```mermaid
flowchart TB
    MVC["Spring MVC"]
    CONTROL["hyperraft-control"]
    CLIENT["hyperraft-client<br/>Control API"]
    CLUSTER["HyperRaft Cluster"]

    MVC --> CONTROL
    CONTROL --> CLIENT
    CLIENT --> CLUSTER
```

Allowed:

```text
Spring MVC
→ hyperraft-control
→ hyperraft-client Control API
```

Forbidden:

```text
hyperraft-control
X→ hyperraft-runtime internals

hyperraft-control
X→ ReplicaAgent

hyperraft-control
X→ StateAgent

hyperraft-control
X→ StorageAgent

hyperraft-control
X→ mutable Replica / StateMachine objects
```

## 21. Rules

- Control Plane is a management product, not a Raft runtime component.
- Dashboard and CLI use Admin API.
- Admin API uses Spring MVC style layering.
- Controller contains no Raft or management-domain logic.
- Control Service orchestrates management use cases.
- Control operations use `hyperraft-client` Control API.
- Control Plane never mutates Runtime internals directly.
- Management permissions are independent from Raft Replica Role.
- Membership changes become authoritative only through the Raft membership protocol.
- Leadership transfer is requested by Control Plane and executed by Raft.
- Routing management does not turn Control Plane into a Data Plane router.
- Release state is Control Plane state, not Raft application state.

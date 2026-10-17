# Control Plane Management MVP: ownership and boundaries

This document activates the management phase of `hyperraft-control-plane`.
The [module architecture](../../04-Module-Architecture/12-Control-Plane.md)
owns dependencies; Placement and Rebalance retain their existing algorithm and
reconciliation sources of truth. The Control process is optional for the data
plane and never owns Raft Membership, leadership, or Replica state.

## Existing capability audit

`ControlClient` already supplies bounded correlated Admin RPC over Aeron.
`AdminCommand.Observe` returns local hosted state, effective Membership,
Leader hint, term, commit index, and Leader replication progress.
`RebalanceClientAdministration` observes every configured Node and delegates
Replica Lifecycle, Membership, and Leadership commands. `PlacementPlanner`
computes immutable targets; `RebalanceExecutor` owns one-action convergence
and bounded shared workers. Snapshot capture and inspection are implemented
Admin RPC v5 commands delegating to the Server's existing Snapshot entry points.

No previous document defined a Control authentication mechanism, durable
Control metadata store, Routing desired-state protocol, Release state model,
or production observability provider. This MVP defines a deployment-supplied
`AdminAuthenticator` with an optional in-process API key adapter. Routing
requires a separate owning design. Service deployment/Release is explicitly
excluded; naming it in the product architecture does not authorize an endpoint.

## Target object model

| Owner | Responsibility and state |
| --- | --- |
| `ControlPrincipal` and `ControlResource` | Immutable authenticated identity, grants, and Cluster/Node/Group scope. No HTTP or Spring type crosses inward. |
| `AuthorizationPolicy` | Central default-deny permission and resource check. Roles only collect typed permissions. |
| HTTP authentication adapter | Converts a configured credential into a `ControlPrincipal` before dispatch; never sends credentials to the Cluster. |
| `ControlOperation` | One admitted mutation, its immutable view, legal transitions, and safe failure. It is diagnostic state, never Raft truth. |
| `OperationRegistry` | Bounded admission, identity-scoped idempotency, resource conflict leases, and recent terminal views. |
| `OperationCoordinator` | One shared, bounded worker lane for Control work; no per-Group worker. HTTP threads only admit and return an ID. |
| Capability controls | Cluster/Node/Group reads, Membership, Leadership, Snapshot, Placement, and Rebalance orchestration through Client/Admin and existing planners/executor. Each reconciles actual state before success. |
| HTTP Admin adapter | Versioned HTTPS request/response mapping, validation, typed safe errors, pagination, and a thin same-origin Dashboard surface. |
| CLI | HTTPS client of the same Admin API; it owns no Raft semantics or Aeron endpoint. |

Existing `ControlClient`, `RebalanceClientAdministration`, `PlacementPlanner`,
and `RebalanceExecutor` remain the mechanism owners. A new Snapshot Admin
command is justified by the existing public Snapshot capability; it must use
the Server's `captureSnapshot` rather than a second capture algorithm.

## Operation and failure contract

An HTTP mutation authenticates, authorizes its typed permission and scope,
validates input, reserves a bounded operation slot, and returns `202` with an
OperationId. Idempotency binds principal, operation type, resource, key, and a
request fingerprint. Reusing a key with different input is a conflict.
Admission rejects a full lane before returning success. Operations carry only
intent and progress, never a durable copy of Raft actual state.

After an Admin timeout or lost response, a workflow reads actual Membership,
Leader, Snapshot boundary, or Placement again. If the effect cannot be proven,
it reports `INDETERMINATE`; a transport timeout alone never establishes failure
or success. Rebalance status is read from its existing Executor view. Group
conflicts are per resource, with no global Control lock. Cancellation stops
future Control steps and cannot undo committed Raft transitions.

The external error vocabulary is typed and safe: validation, authentication,
authorization, not found, conflict, backpressure, unavailable, timeout,
indeterminate, and internal. Internal exception text, paths, credentials, and
stack traces never enter responses. Audit events are separate immutable
security records and omit the credential.

## Thread and I/O ownership

The HTTP adapter owns bounded request workers. The Control operation lane is
created through the shared `ExecutorFactory` template and is individually
closed by the process. `ControlClient` retains its one existing poller;
`RebalanceExecutor` retains its existing shared workers. No Controller accesses
Runtime, Consensus, Storage, or Aeron implementation classes. Blocking Admin
observations run on the operation lane when part of a mutation. Read endpoints
have explicit small timeouts and pagination.

## Pattern opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| Stable management entry | Facade | Use a thin composition entry; keep capability state in its owner. |
| HTTP and Admin RPC boundaries | Adapter | Keep HTTP DTO and Aeron implementation outside Control domain. |
| Bounded mutations | Command and State | Operation object owns legal lifecycle; coordinator owns admission. |
| Permission with scope | Policy / Specification | One default-deny policy, typed permissions, immutable resource scope. |
| Views and identifiers | Value Object | Immutable snapshots separate desired, operation, and Raft actual state. |
| Generic workflow engine | Rejected | The phase has concrete capability workflows and no independent workflow language. |
| New placement/rebalance strategy | Rejected | Existing owning algorithms already implement these decisions. |

## Single-instance metadata and recovery

`FileNodeIntentStore` owns desired DRAINING intent in a versioned, checksummed
small image. `FileOperationAdmissionStore` owns bounded identity-scoped
idempotency receipts; it does not store Raft actual state or make a prior
operation successful after a crash. Both publish by forced same-directory
temporary file and atomic replacement. The Node store owns an exclusive
directory lock for the entire Control process lifetime. A corrupt image,
cluster mismatch, or second writer fails closed. This is a single-instance
deployment contract; it is not distributed Control coordination.

The admission receipt is written before a worker receives a mutation. After
restart, every recovered OperationId is `INDETERMINATE`, and a retry with the
same principal, resource, type, key, and fingerprint returns that ID without
re-executing it. A new key starts a fresh actual-state reconciliation. A
persisted Node drain intent is resubmitted with a new recovery operation when
the process starts. The source of truth for completion remains actual Replica
hosting and committed Membership. Audit is a separate deployment-supplied
sink, not part of this diagnostic receipt file.

The receipt file retains up to the configured history capacity (maximum
4096); recovered indeterminate receipts are not automatically evicted. On
capacity exhaustion new operations fail with backpressure until an operator
performs an explicit reviewed retention migration. The directory must be on
a filesystem supporting atomic same-directory replacement and directory
force. Multi-instance failover or shared filesystems are outside this MVP.

The Discovery Registry supplies Node topology, not a complete Group catalog.
`ControlProcessConfig.completeGroupInventory` is an explicit deployment
attestation. Node drain refuses admission when it is false; otherwise a
configured subset could falsely report that a Node has no remaining hosted
Groups. The process scans every configured Group and verifies actual hosting
and Membership before reporting drain success. A future authoritative Group
catalog should replace the manual attestation.

## Design blockers and limits

Routing has no owned desired-state, persistence, or mutation contract in the
repository and remains unavailable until that design exists. Service deployment
and Release are explicitly excluded; deployment remains manual.
Server-local metrics/export are implemented. The independent Control exporter
is outside the approved Observability scope; the Admin health endpoint reports
process readiness only. Group creation still lacks a documented
bootstrap contract through the existing Lifecycle API. The current Rebalance
observation requires every configured Node to respond; Group/Node inspection
therefore reports unavailable when any Node is unreachable, even if a Raft
quorum remains healthy. Additive sampled `/inventory` reads now tolerate partial
coverage for presentation; they never feed mutation reconciliation. See the
[management read model](06-Management-Read-Model.md). Large inventory scans need a future bounded batch
observation API before they can serve the 10,000-Group scale target.

Internal Admin RPC wire version 5 adds Snapshot commands and applied index.
Client and Server must be upgraded together; this change does not provide a
mixed-version rolling upgrade protocol.

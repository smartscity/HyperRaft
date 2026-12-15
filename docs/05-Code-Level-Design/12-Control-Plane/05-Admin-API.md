# Control Admin API v1

The optional Control process binds a caller-provided TLS identity through
`ControlHttpsServer`. All API routes use `/api/v1`. The caller supplies a
`ControlClient`, cluster registry, Group inventory, authentication provider,
authorization grants, audit sink, execution bounds, and a local metadata
directory. The process never listens on a Raft Server or owns the data plane.
`ControlProcess` assembles and closes the Control-owned workers and listener;
the caller retains ownership of the supplied Client.

## Authentication and browser policy

Every API request requires exactly one `Authorization: Bearer <credential>`
header. `AdminAuthenticator` maps it to a `ControlPrincipal`, then the
capability owner checks a typed permission and Cluster/Node/Group scope.
`ApiKeyAuthenticator` is a minimal adapter for deployment-supplied keys of
32–512 characters. It stores SHA-256 digests, never serializes keys, and
compares digests with `MessageDigest.isEqual`. Credential provisioning and
rotation are deployment-specific. There are no cookies and no CORS response
headers. The same-origin Dashboard holds its key only in page memory and
calls the API; it never speaks Aeron. The CLI also calls only HTTPS API routes
and obtains its key from `HYPERRAFT_ADMIN_KEY`.

## HTTP dispatch and ownership

`AdminApiHandler` authenticates requests and binds top-level paths to
capability adapters once per handler. `AdminRequest` parses the path and
bounded query on the HTTP worker. Its JSON and idempotency accessors are
lazy so an ignored body cannot replace a permission or upgrade rejection.
`AdminResponse` carries the status and projected payload. Only the handler
writes the response and closes the exchange. Failure during response output
does not start a second response.

| Adapter | Responsibility |
| --- | --- |
| `ClusterApi` | Cluster status, sampled inventory via `InventoryApi`, Node reads, drain and placement preview |
| `GroupApi` | Group reads and mutations, diagnostics, capability and state reads via `ReplicaStateApi` |
| `OperationApi` | Lists via `OperationCatalog`, owner selection for details, history and cancellation |
| `LeadershipApi` | S1 preparation, execution and recovery bound to the transfer identity |
| `RebalanceApi` | S2 plans, governed operations and upgrade checks on legacy writes |
| `AdminErrors` | Safe typed error projection, including permission-filtered conflict links via `OperationCatalog` |

A known S2 operation takes precedence over S1 or generic operation routes.
The adapters do not own worker queues, mutate Raft state or retain exchanges
after dispatch.

## Resource routes

| Method | Path | Permission | Result |
| --- | --- | --- | --- |
| GET | `/health` | `CLUSTER_READ` | Control listener readiness |
| GET | `/cluster` | `CLUSTER_READ` | Cluster ID and bounded counts; legacy health remains `UNKNOWN`; sampled health is exposed separately under `/inventory` |
| GET | `/inventory/summary` | `CLUSTER_READ` | Sampled counts, advisory health and coverage |
| GET | `/inventory/nodes` | `NODE_READ` on Cluster | Filtered/sorted/paged Node summaries and coverage |
| GET | `/inventory/nodes/{nodeId}` | `NODE_READ` on Node | One sampled Node summary and coverage |
| GET | `/inventory/groups` | `GROUP_READ` on Cluster | Filtered/sorted/paged Group summaries and sample timestamps |
| GET | `/inventory/nodes/{nodeId}/telemetry` | `NODE_READ` and `DIAGNOSTICS_READ` on Node | Paged local Group diagnostics or scalar metrics from a configured exporter |
| GET | `/nodes?offset=&limit=` | `NODE_READ` on Cluster | Paginated Node IDs |
| GET | `/nodes/{nodeId}` | `NODE_READ` on Node | Endpoint, durable operational intent, observed hosted Groups and role counts |
| POST | `/nodes/{nodeId}/drain` | `NODE_DRAIN` | Node drain OperationId |
| GET | `/groups?offset=&limit=` | `GROUP_READ` on Cluster | Paginated Group IDs |
| GET | `/groups/{groupId}` | `GROUP_READ` on Group | Actual Leader, term, committed/effective Membership, indices, Replica availability, Snapshot descriptor when available |
| POST | `/groups/{groupId}/membership` | `MEMBERSHIP_CHANGE` | Membership OperationId |
| POST | `/groups/{groupId}/leadership` | `LEADERSHIP_TRANSFER` | Leadership OperationId |
| GET | `/groups/{groupId}/snapshots` | `GROUP_READ` | Latest durable Snapshot descriptor |
| POST | `/groups/{groupId}/snapshots` | `SNAPSHOT_TRIGGER` | Snapshot OperationId |
| GET | `/placement/preview?offset=&limit=&groupId=` | `PLACEMENT_PLAN` | Pure Planner targets and diagnostics; optional Group filter |
| GET | `/groups/{groupId}/rebalance` | `GROUP_READ` | Executor diagnostic status if one exists |
| POST | `/groups/{groupId}/rebalance` | `REBALANCE_EXECUTE` | Rebalance OperationId for a fresh Planner target |
| GET | `/operations?offset=&limit=&nodeId=&groupId=&type=&status=` | `OPERATION_READ` on selected scope | Paginated operation views |
| GET | `/operations/{operationId}/events` | `OPERATION_READ` on resource | Bounded typed timeline with recovery and truncation metadata |
| GET | `/operations/{operationId}` | `OPERATION_READ` on resource | One operation view |
| DELETE | `/operations/{operationId}` | `OPERATION_CANCEL` on resource | Cooperative cancellation request |
| GET | `/diagnostics/groups/{groupId}` | `DIAGNOSTICS_READ` and `GROUP_READ` on Group | Bounded safe actual Group summary and Replica availability |

Paths above are relative to `/api/v1`. Unknown IDs return `404`; bounded
lists use `offset >= 0` and `1 <= limit <= 100`. Node and Group pages return
`items`, `offset`, `limit`, and `total`. Operation pages now include a filtered
`total` and order by submission time, newest first. Placement preview returns
those same page fields with overall Planner diagnostics; `groupId` selects one
target without changing the Planner result. The Group inspection and
Node aggregation read actual state; they can fail when the Client observation
cannot reach every configured Node. They do not substitute Control intent for
Raft state. Snapshot metadata is queried through the Admin RPC Snapshot
command and never contains payload bytes.

## Sampled read queries

Inventory list routes accept `offset`, `limit`, `search` (case-insensitive ID
substring), `health` (HEALTHY/DEGRADED/UNHEALTHY/UNKNOWN), `sortField` and
`sortOrder` (asc/desc). Nodes additionally accept `state`
(ACTIVE/DRAINING/UNAVAILABLE); Groups accept `membership`
(STABLE/JOINT/UNKNOWN) and an exact `leader` Node ID. Node sort fields are
nodeId/groupCount/voterCount/learnerCount/leaderCount; Group sort fields are
groupId/term/commitIndex/appliedIndex/voterCount/learnerCount. Sorting precedes
paging, null sorts last in either direction, and ID breaks ties. Unknown query
fields or invalid values return 400. Values are bounded to 256 characters.

Node telemetry accepts `section=groups|metrics`, `prefix=all|storage|queue|snapshot|recovery|client|raft|replication`,
`offset` and `limit`. Missing telemetry is a successful read with typed
`availability` and UNKNOWN health, empty samples and no fabricated values.
The history route has at most 128 events, preserving the first and latest
127, and exposes `discardedEvents` and `recovered`. These new routes do not
change legacy ID lists, strict mutation reconciliation, wire schemas or
persistent records. Detailed semantics and bounds belong to the
[management read model](06-Management-Read-Model.md).

## Mutation contract

Every POST mutation requires exactly one `Idempotency-Key` (1–128
characters). The response is `202` and an Operation view with a stable
`operationId`. The same principal, resource, type, key, and semantic input
return the same operation. A changed input with the same key returns
`OPERATION_CONFLICT`. Accepted work uses one bounded shared worker lane;
per-Group resource leases prevent concurrent conflicting actions. Cancellation
stops future steps at a safe boundary and cannot undo a committed Raft change.

Membership JSON is `{ "action": "ADD_LEARNER", "target": "node-1" }`.
Actions are `ADD_LEARNER`, `REMOVE_LEARNER`, `PROMOTE_LEARNER`, `ADD_VOTER`,
`REMOVE_VOTER`, and `REPLACE_VOTER`. Replacement also requires `source` and
may set `retainSourceAsLearner`. Leadership JSON is
`{ "target": "node-1" }`. Drain, Snapshot, and Rebalance POSTs have no body.
Dangerous Dashboard actions require browser confirmation. The `placement`
route is read-only; Rebalance recalculates the target before executing it.

Control operation status is diagnostic and never Raft truth. It can be
`PENDING`, `RUNNING`, `CANCEL_REQUESTED`, `SUCCEEDED`, `FAILED`, `CANCELLED`,
or `INDETERMINATE`. A lost Admin response prompts actual-state observation;
an unproven effect is `INDETERMINATE`. Recovered receipt IDs are always
`INDETERMINATE` until a separate new-key reconciliation attempt proves state.
Node drain additionally requires the deployment to attest that its configured
Group inventory is complete. Cancelling a drain clears future desired
DRAINING intent at a safe boundary but does not undo changes already committed
by Rebalance.

## Errors and limits

Errors contain `code`, a fixed safe `message`, nullable `resource`, nullable
`operationId`, and `retryable`. Validation is `400`; missing auth `401`;
denied permission `403`; unknown resource `404`; conflict/indeterminate
`409`; admission pressure `429`; unavailable/stopped `503`; timeout `504`;
unexpected internal failure `500`. No exception text, credentials, storage
paths, or stack traces are returned. JSON bodies are limited to 16 KiB;
query text is limited to 2 KiB. HTTP and operation worker counts and queues
are configured and bounded. No benchmark is part of this phase.
The HTTP adapter consumes an ignored request body before publishing its final
response, including early error responses, so the next exchange cannot overlap
application-owned body cleanup. `AdminRequestBody` owns JSON reading and this
discard policy. Discard reads at most 16 KiB plus one byte; a larger unread body
sets `Connection: close`, while preserving the route's existing status and error
code. The JDK still owns exchange/connection termination. No unbounded application
drain, request retry or new worker is added.
The JDK HTTPS adapter has no per-connection slow-client deadline of its own;
deploy it behind an ingress that enforces request header/body timeouts and
connection limits. Operation admission pressure returns typed `429`, while
HTTP executor saturation may end a connection before a JSON error can be
written.

Every newly admitted mutation publishes a credential-free audit event before
worker dispatch and a terminal event after completion. Deployments must supply
an audit sink. `FileControlAuditSink` is a local forced journal with one
rotated predecessor and an explicit size limit; it requires the same directory
lock held by `FileNodeIntentStore`. Audit records are separate from operation
receipts and never establish Raft state.

## Known unavailable capability

Group creation has no reviewed bootstrap contract through existing Replica
Lifecycle and Membership. Routing has no owned desired-state or persistence contract. Their mutation
routes are absent. Service deployment/Release is explicitly excluded; deployments
remain manual. An independent Control
metrics exporter is outside the approved [Observability boundary](../../observability/07-Acceptance-Status.md);
Server-local export is implemented. `/health` reports only process readiness
and must not be interpreted as Raft quorum health.


## R2 lifecycle API proposal — IN_REVIEW, not implemented

The current POST Rebalance route above recomputes a fresh target. The
[S2.1 Rebalance contract](03-Rebalance.md) requires an immutable preview plan
and matching execution digest/revision; this is an explicit future API
compatibility change, not current behavior. Bootstrap, standby, switchover,
disaster promotion and resume are proposals in the [review entry](07-Deferred-Lifecycle-Contracts.md).
Raw diagnostic roles also remain current; the derived role view is proposed
in the [domain contract](../../02-Domain-Model/05-Replica-Roles-And-DR.md).
No OpenAPI or endpoint implementation changes occur in this revision.

## R3-S1 state and transfer — approved implementation

[Replica state API](16-Replica-State-API.md) defines the new role/progress view,
including CANDIDATE displayed as “选举中”, and the capabilities route.
[Transfer operations](17-Leadership-Transfer-Operations.md) defines separate
prepare/execute routes, operation-bound recovery, persisted send intent and
retirement evidence. Its terminal historical outcome and current retry
admission are deliberately separate. Recovered transfers must not use a new
key to resend the original mutation.

S1 rejects the existing one-step leadership POST with
TRANSFER_API_UPGRADE_REQUIRED; the historical route table above is superseded
for this mutation by Control 17. HTTP/CLI/MGT use persisted preparation and one
operation-bound execute. Recovery GET is read-only; manual term revalidation
requires its separate permission and a matching operation revision.
Current acceptance is recorded in [22](22-S1-S2-Implementation.md).

## R3-S2.2 plan API — approved implementation

The [plan API](19-Rebalance-Plan-API.md)
owns new plan creation/read/execute and operation-bound recovery routes,
canonical digests, idempotency, scoped permissions and error semantics.
[Plan persistence](20-Rebalance-Plan-Persistence.md) owns atomic admission and
restart reconstruction. S2 operations do not use new-key replay of old receipts.
Activation rejects the old unbound Rebalance POST instead of silently replanning;
governed cancellation requires an operation revision and idempotency key.
For governed deployments, the legacy Membership, Drain and immediate
Rebalance mutations in the table above return an upgrade requirement after
authorization. The [implementation record](22-S1-S2-Implementation.md)
tracks the approved S1 and S2 scope.

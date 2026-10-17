# HyperRaft MGT Console

## Object and lifecycle model

| Owner | Responsibility |
| --- | --- |
| Umi Max / ProLayout | Left navigation, header, route lifecycle, locale, and Ant Design locale. |
| Ant Design ProComponents | ProTable, ProDescriptions, ProCard, ModalForm, and PageContainer interaction. |
| `src/services/hyperraft-mgt` | OpenAPI-generated request functions from the checked Admin API schema. |
| `src/services/admin.ts` | Small typed adapter for page indices, one mutation idempotency key, and encoded path IDs. |
| React Query | Cached bounded reads for Cluster, detail, snapshot, and operation views; operation detail polls only until terminal. |
| Pages | Present server state and accept operator intent. No Raft or Placement algorithms. |
| `server.mjs` | Fixed-origin API proxy, deployment credential injection, static assets, and bounded HTTP ingress. |

The browser creates an `Idempotency-Key` for each distinct mutation intent and
retains it for a retry after an ambiguous response. Its pending-key cache is
bounded to 128 intents. After `202`, it navigates to a deep-linkable Operation
detail and releases the key. The Control backend retains the authoritative
idempotency and reconciliation contract. Confirmation is a UI
safety affordance, not a Raft validation mechanism. Placement preview is
read-only and separate from the Rebalance execution route.

## Pattern opportunities

| Problem | Candidate | Decision |
| --- | --- | --- |
| HTTP contract | Adapter | Generated client plus one page mapper; pages do not call `fetch`. |
| Status display | Presentation policy | One StatusTag maps state to locale and color. |
| Route and layout | ProLayout | Reuse Umi Max, including menu locale and breadcrumbs. |
| Mutation tracking | Operation link | Redirect to the backend Operation ID; do not recreate a workflow engine. |
| Frontend authorization | Rejected | User explicitly excludes login/RBAC and the backend already enforces access. |
| Generic CRUD abstraction | Rejected | Pages have distinct Control semantics and ProComponents already supplies forms/tables. |

## Admin API gaps

- Node and Group lists contain IDs only. Count columns, state filters, and
  count/term/index server sorting require an owned backend summary contract.
- Node detail returns its complete hosted-Group ID list without paging. The
  Console renders at most 100 links and states the full count until the Admin
  API supports a paged Node/Group relationship.
- Operation history now returns a filtered total and newest-first order, but
  there is no requested arbitrary sort field or phase/event timeline history.
- Group `JOINT` observation has no separate previous/next membership sets.
  The page warns and does not present the union as a stable configuration.
- Replica runtime roles other than the known Leader are not exposed.
- Cluster quorum health, Node health, storage diagnostics, and production
  metrics are not exposed through the Control/MGT API. Server-local metrics,
  diagnostics and health have their own implemented exporter; an independent
  Control exporter remains outside the approved Observability scope.
- Placement preview computes one complete Plan before paging its returned
  targets. The Admin API needs batched observation to meet large-Group scale.
- Group creation, Routing, and Release remain documented Control design
  blockers and have no MGT menu items.

The existing Control Admin API v1 document owns route and error semantics.
`config/admin-api.json` projects only implemented routes and is regenerated
with `pnpm openapi` when that contract changes.

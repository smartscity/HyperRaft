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

## Implemented sampled management views

The existing Apple-inspired light theme, system fonts, rounded cards and blue
accent remain shared across Overview, inventory lists, details and diagnostics.
Overview and Cluster use `/inventory/summary`; Node/Group lists use server-side
filtering, sorting and pagination. Node detail uses the same sampled summary
contract and displays coverage. Hosted Group links are rendered as a paginated
table over the bounded legacy response. Group rows label stale observations,
commit status and observed time. Missing aggregate counts remain dashes.

Operation detail renders the backend timeline, including sampled rebalance
phases, failures, progress, recovery and truncation. It refreshes related
resource caches after a terminal result. Node storage/diagnostics and the
Diagnostics page share `NodeTelemetryPanel`, consuming paged Server-local
metrics and roles through authorized Control reads. Metric values preserve
original numeric strings; no rates, p99, zero-filled failures or quorum claims
are invented. English and Chinese locale keys cover these views.

## Remaining boundaries

- Group JOINT observation has no separate previous/next membership sets.
  The page warns and does not present the union as a stable configuration.
- Node diagnostics expose local runtime roles; the legacy Group replica view
  still exposes availability and the known Leader, not every runtime role.
- Health is advisory sampled availability, not proof of quorum or writeability.
  The independent Control exporter remains outside Observability scope.
- Hosted-Group relationships still use a bounded full legacy response; UI
  pagination does not turn it into server-side relationship paging.
- Placement preview computes one complete Plan before paging. Large-inventory
  refresh and planning performance have not been accepted or benchmarked.
- Group bootstrap and cross-Cluster Routing require their own reviewed safety
  contracts. They have no mutation endpoints/menu items. Service deployment
  and Release are explicitly excluded; publishing remains manual.

The existing Control Admin API v1 document owns route and error semantics.
`config/admin-api.json` projects only implemented routes and is regenerated
with `pnpm openapi` when that contract changes.

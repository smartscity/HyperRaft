# Query

**Purpose and usage.** Business-supplied read-only input for StateMachine.query after its consistency barrier. **Package:** `api.application`; **module:** `hyperraft-api`. The caller retains an immutable/owned input through asynchronous execution; StateAgent does not hold a reused SDK buffer without a lease. See [read flow](../../flows/03-Read-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `payload` | `Q` | Yes | Opaque application query data |
| `consistency` | `ReadConsistency` | Yes | Requested read consistency |

## Purpose and usage

Read-only business request executed after the selected consistency barrier. **Domain:** `application`. **Package:** `api.application`; **module:** `hyperraft-api`. Business provides it; StateAgent executes it only behind the selected validated read barrier. **Where used:** [`03-Read-Flow.md`](../../flows/03-Read-Flow.md). See the [domain index](00-README.md) for neighboring structures.

`ReadOptions` does not repeat consistency. Query returns an owned business Result through QueryResult only when extra observed-index/consistency metadata is needed. MVP0 retains the common StateMachine.query method but has no query ingress.

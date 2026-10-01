# NodeId

**Purpose and usage.** Stable peer identity value for Group membership and authenticated peer routing. **Package:** `api.identity`; **module:** `hyperraft-api`. Configuration supplies it; Core and Runtime compare it without deriving voting rights from Endpoint. Immutable for the Node lifecycle. See [election flow](../../flows/05-Election-Flow.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `value` | `String` | Yes | Stable Node identity |

## Purpose and usage

Stable logical node identity; discovery resolves it to a transport Endpoint and membership references it. **Domain:** `identity`. **Package:** `api.identity`; **module:** `hyperraft-api`. Immutable value supplied by configuration or validated protocol input; valid for the identity lifetime. **Where used:** [`05-Election-Flow.md`](../../flows/05-Election-Flow.md). See the [domain index](00-README.md) for neighboring structures.

Identity value is 1..128 UTF-8 bytes, with no implicit case normalization. It is never inferred from Endpoint/IP or reused as a requestId. See [identity format constraints](../../14-Code-Level-Design/26-Supporting-Types.md).

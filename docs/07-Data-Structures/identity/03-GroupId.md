# GroupId

**Purpose and usage.** Stable Group identity used by Raft, SDK, storage and Header scope. **Package:** `api.identity`; **module:** `hyperraft-api`. Configuration/SDK supply it; Runtime validates it at ingress. Immutable for the Group lifecycle. See [Header](../message/01-Header.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `value` | `String` | Yes | Stable Group identity |

## Purpose and usage

Identifies an independent consensus/recovery/election domain for client and peer routing. **Domain:** `identity`. **Package:** `api.identity`; **module:** `hyperraft-api`. Immutable value supplied by configuration or validated protocol input; valid for the identity lifetime. **Where used:** [`01-Client-Connect-Flow.md`](../../flows/01-Client-Connect-Flow.md). See the [domain index](00-README.md) for neighboring structures.

Identity value is 1..128 UTF-8 bytes, with no implicit case normalization. It is never inferred from Endpoint/IP or reused as a requestId. See [identity format constraints](../../14-Code-Level-Design/26-Supporting-Types.md).

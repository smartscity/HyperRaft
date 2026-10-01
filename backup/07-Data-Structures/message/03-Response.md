# Response<T>

**Purpose and usage.** Logical communication response envelope, separate from an application's [Result](../application/15-Result.md). **Package:** `api.message`; **module:** `hyperraft-api`. Peer Runtime or server ingress constructs it only when its family's durability/processing gate allows a reply; Codec owns physical encoding. SDK or ReplicaAgent consumes it after Header and pending-context validation. See [Header](01-Header.md), [Request](02-Request.md) and [public API](../../14-Code-Level-Design/03-Public-API.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `header` | `Header` | Yes | Echoed correlation with source/target reversed |
| `body` | `T` | Yes | Family-specific result or typed error data |

A positive VoteResult follows forced term/vote; a positive ReplicationResult follows the required WAL force. The envelope itself proves neither quorum commit nor application Apply. Remote platform failures are encoded as bounded error data; Java RequestException is constructed at the SDK completion boundary, never serialized as an Exception object. Diagnostics in Header do not become part of the deterministic result.

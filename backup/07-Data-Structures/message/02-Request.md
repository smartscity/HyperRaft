# Request<T>

**Purpose and usage.** Logical communication request envelope. **Package:** `api.message`; **module:** `hyperraft-api`. SDK or peer Runtime supplies `header: Header` and `body: T`; Codec may project them into a preallocated physical frame. The envelope is valid for one correlated attempt, while its body follows its own lease. See [Header](01-Header.md), [Response](03-Response.md), [Vote](../consensus/19-Vote.md) and [Replication](../consensus/17-Replication.md).

| Field | Type | Required | Description |
|---|---|---|---|
| `header` | `Header` | Yes | Routing/correlation, verified against connection |
| `body` | `T` | Yes | Family-specific logical request body |

`Request<Vote> → Response<VoteResult>` and `Request<Replication> → Response<ReplicationResult>` are protocol pairings. A heartbeat is a Request<Replication> with zero entries. One-way notifications and storage/event records do not acquire fictitious Responses. RequestId is one exchange; electionId identifies one election across several exchanges; idempotency key survives client retries. Cross-process deadline conveys remaining budget rather than an absolute `nanoTime` value.

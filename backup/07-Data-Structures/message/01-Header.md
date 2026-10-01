# Header

**Purpose and usage.** One logical correlation and routing header for communication requests/responses, distinct from Raft authority and application results. **Package:** `api.message`; **module:** `hyperraft-api` (JDK and API identities only). SDK or peer Runtime creates it, Codec encodes it, and the receiving Runtime validates it against the authenticated connection before dispatch. It is valid for one correlated message; no Header enters a canonical command digest, deterministic StateMachine input, Runtime output or business snapshot. See [Request](02-Request.md), [Response](03-Response.md) and [Codec design](../../14-Code-Level-Design/17-Codec-Compression.md).

| Field | Type | Requirement | Meaning |
|---|---|---|---|
| `scope` | `MessageScope` | Required | `Group(clusterId, groupId)` or `Cluster(clusterId)`; cluster-level control has no synthetic Group |
| `requestId` | `long` | Required | One attempt's correlation value within the source session/generation; not an election or idempotency identity |
| `source` | `MessageParty` | Required | `Peer(NodeId)` or `Client(ClientSessionId)`; a client never impersonates a Node |
| `target` | `MessageParty` | Required | Destination party; response reverses source/target |
| `sessionGeneration` | `long` | Required | Incarnation of the connection/session that minted requestId |
| `diagnostics` | optional bounded `DiagnosticExtension` view | Optional | Trace correlation only; not a trust or consensus input |

`MessageScope` has immutable `GroupScope(clusterId, groupId)` and `ClusterScope(clusterId)` variants. `MessageParty` has immutable `PeerParty(nodeId)` and `ClientParty(clientSessionId)` variants; `ClientSessionId` is a value, not a NodeId. `DiagnosticExtension` is a bounded optional view, not an extensible authority map. These are API values defined by this header contract, not extra service layers. Peer messages require Peer source and Peer target; client calls require Client source and Peer target. The actual connection/session proves source identity; an untrusted Header cannot authenticate itself. Responses echo requestId, scope and sessionGeneration after reversing source/target. A response is accepted only against a pending record matching family, source, target, scope, generation and protocol-specific term/election/log context. Reconnect/restart increments generation or changes session identity before requestId reuse.

Physical Codec defines a versioned fixed prefix and a bounded optional extension region. It rejects duplicate required fields, impossible family combinations, malicious lengths, unsupported required extensions and unknown incompatible versions. Unknown optional extensions may be skipped by length. Trace/span IDs and connection IP are diagnostics; actual IP comes from transport metadata. Encoding changes cannot silently reuse old family/type/schema IDs or claim byte compatibility. Hot-path physical views are preallocated; this logical schema does not require per-message maps or Strings.

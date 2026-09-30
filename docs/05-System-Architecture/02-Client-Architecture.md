# HyperRaft Client SDK Architecture

One embeddable `hyperraft-client` SDK exposes **Business API** and **authorized Control API** capability surfaces. SDK is a library, not a standalone gateway or an Agent.

```mermaid
flowchart TB
 APP[Business Gateway / Worker] -->|Java API| SDK[HyperRaftClient.open config]
 CTRL[Control Service] -->|Authorized Java API| SDK
 SDK --> DISC[ClusterDiscovery / Group Directory]
 SDK --> ROUTE[GroupRouter / Leader Cache / Redirect]
 SDK --> TM[ClientTransport / Aeron UDP]
 SDK --> POL[Timeout / Bounded Retry / Backpressure / Request Identity]
 SDK --> H[HyperRaftGroup: logical Group handle]
 H -->|submit / query| ROUTE
 ROUTE --> TM -->|Client Protocol, GroupId in envelope| NODE[Node / target Replica]
```

## Public API (illustrative contract)

```java
try (HyperRaftClient client = HyperRaftClient.open(clientConfig)) {
    HyperRaftGroup account = client.connect(accountGroupId);
    CompletionStage<CommandResult> result = account.submit(command, requestOptions);
    CompletionStage<QueryResult> read = account.query(query, readOptions);
}
```

- `open(config)` validates config and initializes SDK runtime/discovery/transport; it does not start a Raft Node and does not imply a known Leader.
- `connect(groupId)` binds a **logical** Group handle and resolves initial topology/route within the requested timeout. It is not TCP connect; Aeron publications may be lazy/shared. A transiently unavailable Leader must not invalidate an otherwise valid handle. The readiness guarantee must be explicit in implementation.
- `submit` routes to the current Leader. `query` uses the specified read consistency and corresponding route.
- `NOT_LEADER` / transport failure invalidates the route and triggers **bounded** topology refresh. Retries are only automatic under declared deduplication/retry-safe semantics; an unknown command outcome must remain distinguishable from failure.
- `close` stops ingress, resolves outstanding requests according to close policy, and releases SDK-owned resources. Handles become unusable after parent close.

## Internal responsibilities

| Component | Owns | Does not own |
|---|---|---|
| `HyperRaftClient` | SDK resource lifecycle and Group handle registry | Raft election |
| `HyperRaftGroup` | Group-scoped submit/query facade | Peer replication |
| `ClusterDiscovery` | NodeId → Endpoint and Group topology discovery | Membership authority or Leader election |
| `GroupRouter` | Cached Group leader/read route + refresh | Raft term/votes |
| `ClientTransport` | Aeron UDP client sessions/correlation | Business command semantics |
| `RequestPolicy` | deadlines, retries, backpressure, request identity | deciding unknown outcomes are safe to replay |

### Control boundary

Control SDK reuses discovery, transport, and routing but requires an authenticated management identity and **server-side** authorization for every operation. Dashboard/CLI → HTTPS Admin API → Control Service → SDK Control API → Aeron Client Protocol; no direct Runtime dependency.

See `../flows/01-Client-Connect-Flow.md` for the client sequence and `../control-plane/` for management use cases.

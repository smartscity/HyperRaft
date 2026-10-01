# Client SDK Open / Connect Flow

`HyperRaftClient.open` initializes SDK resources; `client.connect(groupId)` binds a **logical** Group handle (not a TCP socket). The client can start before, during, or after Node startup.

```mermaid
sequenceDiagram
 autonumber
 participant App as Business Application
 participant SDK as HyperRaftClient
 participant Disc as ClusterDiscovery
 participant Router as GroupRouter
 participant Trans as ClientTransport (Aeron)
 participant Node as HyperRaft Node
 App->>SDK: open(ClientConfig)
 SDK->>Disc: initialize seed/discovery
 SDK->>Trans: initialize shared transport
 SDK-->>App: client
 App->>SDK: connect(GroupId, deadline)
 SDK->>Disc: resolve group topology
 alt topology available
  Disc-->>SDK: voting members / learner endpoints / leader hint
  SDK->>Router: select candidate route
  SDK-->>App: HyperRaftGroup handle
 else timeout/unavailable
  SDK-->>App: explicit connect failure (client stays open)
 end
 App->>SDK: group.submit(command, requestOptions)
 SDK->>Router: current leader route
 Router->>Trans: send Request<Command> with Header(scope, parties, requestId, sessionGeneration) and remaining budget
 Trans->>Node: Aeron UDP Client Protocol
 alt accepted and outcome confirmed
  Node-->>Trans: Response<LogPosition> after Commit + Apply/finalization
 else NOT_LEADER
  Node-->>Trans: redirect / term hint
  Trans->>Router: invalidate and refresh
  Router->>Disc: resolve topology
  Note over SDK,Node: bounded retry only if identity/dedup contract makes replay safe
 else timeout / lost response
  Node--xTrans: unknown outcome
  Trans-->>App: unknown outcome or safe retry per explicit policy
 end
```

The Client never elects the Leader; it adapts to the Group's Raft state. See `../05-System-Architecture/02-Client-Architecture.md` for API ownership.

The Header is correlated against the authenticated session and pending family/context. A timeout after admission produces RequestException(UNKNOWN), not a rollback claim. The SDK returns the LogPosition body to its caller; the communication Response is not the business Result returned by a StateMachine query.

# 05.09 hyperraft-client

Current packages are `io.hyperraft.client`, `.routing`, `.request`, `.channel`
and `.admin`. Root assembly creates the facade/session; routing owns bootstrap
selection and Leader hints; request owns bounded exchanges and completion;
channel owns the local-offer adapter. ControlClient owns a separate Admin path.
No production response-drop flags or test hooks remain.

[Module architecture](../../04-Module-Architecture/09-Client.md) owns boundaries;
[Client class design](01-Client.md) owns signatures and runtime semantics.
ConnectionManager and generic client transport sketches below are not current
implementation classes.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 05.09 hyperraft-client

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientRouter          (internal)
├── ConnectionManager     (internal)
├── retry
└── control
```

`HyperRaftDiscovery.registry()` supplies static Cluster/Node topology. Internal `ClientRouter` owns dynamic Group assignment and Replica target state, then selects a Node for writes, linearizable reads, or local reads. Internal `ConnectionManager` establishes, caches, reuses, reconnects, and closes Node connections and their associated `RpcClient` instances; `TransportClient.connect(endpoint)` creates one connection, RPC handles Request/Response, and `Connection` moves complete `byte[]` messages. A Group move updates Router state, not the Registry's role or connection data. The Client accepts `TransportConfig` and application `PayloadCodec<?>` registrations directly, selects its provider, and never copies registry settings into Transport configuration. See [Client contract](01-Client.md) and [Registry contract](../14-Discovery/01-HyperRaft-Discovery.md).

## Current MVP packages

The implemented facade and composition root stay in `io.hyperraft.client`.
`routing.ClientRouter` encapsulates bootstrap/Leader-first strategies and bounded
Leader hints. `request.ClientOperations` exposes request execution and lifecycle
operations while keeping all exchanges and admission credits package-private.
`channel.ClientChannel` is the local-offer boundary, with `AeronClientChannel` as
its current adapter. `ClientSession` owns channel and shared executor shutdown.
Public failure types retain their existing API paths. This organization does not
implement the future ConnectionManager described above.

</details>

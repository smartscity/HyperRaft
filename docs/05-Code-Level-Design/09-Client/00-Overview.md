# 05.09 hyperraft-client

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientRouter          (internal)
├── ConnectionManager     (internal)
├── retry
└── control
```

`HyperRaftDiscovery.registry()` supplies static Cluster/Node topology. Internal `ClientRouter` owns dynamic Group assignment and Replica target state, then selects a Node for writes, linearizable reads, or local reads. Internal `ConnectionManager` establishes, caches, reuses, reconnects, and closes Node connections; `TransportClient.connect(endpoint)` creates one connection and `Connection` sends on it. A Group move updates Router state, not the Registry's role or connection data. The Client accepts `TransportConfig` directly, selects its provider, and never copies registry settings into Transport configuration. See [Client contract](01-Client.md) and [Registry contract](../14-Discovery/01-HyperRaft-Discovery.md).

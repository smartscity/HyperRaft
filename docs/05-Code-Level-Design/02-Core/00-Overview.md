# 05.02 hyperraft-core

## Package

```text
io.hyperraft.core
├── identity
├── endpoint
├── cluster
├── membership
│   ├── model
│   └── command
├── command
├── query
├── log
├── state
├── snapshot
├── sink
└── protocol
```

`query` owns `ReadConsistency`. `membership.model` owns current membership state; `membership.command` owns `MembershipChange` and `MembershipChangeType`. The separate `hyperraft-discovery` module owns `HyperRaftDiscovery` and its static-topology `Registry`, which consume Core `ClusterId`, `Node`, `NodeId`, and `Endpoint`.

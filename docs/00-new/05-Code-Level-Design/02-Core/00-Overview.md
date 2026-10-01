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

`query` owns `ReadConsistency`. `membership.model` owns current membership state; `membership.command` owns `MembershipChange` and `MembershipChangeType`. Node discovery belongs to the separate `hyperraft-discovery` module, which consumes Core `Node`, `NodeId`, and `Endpoint`.

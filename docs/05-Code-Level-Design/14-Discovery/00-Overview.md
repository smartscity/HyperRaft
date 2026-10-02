# 05.14 hyperraft-discovery

```text
io.hyperraft.discovery
├── HyperRaftDiscovery
└── Registry
```

This module depends only on `hyperraft-core` and `hyperraft-tools`. It supplies immutable Cluster/Node topology snapshots using Core `ClusterId`, `NodeId`, `Node`, and `Endpoint`. Client, Runtime, and Server depend on this module; Core does not depend on it. The [Registry contract](01-HyperRaft-Discovery.md) owns the field schema.

`ClientRouter` remains internal to Client and owns dynamic Group routing state. Discovery does not route requests, decide Replica roles, or own connection handles. Registry-specific implementations belong in future independent adapter modules (`hyperraft-discovery-nacos`, `hyperraft-discovery-etcd`, `hyperraft-discovery-consul`), outside this module.

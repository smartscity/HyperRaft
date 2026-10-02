# 05.14 hyperraft-discovery

```text
io.hyperraft.discovery
├── NodeDiscovery
└── ConfigNodeDiscovery
```

This module depends only on `hyperraft-core` and `hyperraft-tools`. It resolves `NodeId -> Node -> Endpoint` using Core types. Client, Runtime, and Server depend on this module; Core does not depend on it.

`LeaderLocator` remains in Client and owns `GroupId -> Leader Endpoint` lookup. Registry-specific implementations belong in future independent adapter modules (`hyperraft-discovery-nacos`, `hyperraft-discovery-etcd`, `hyperraft-discovery-consul`), outside this module.

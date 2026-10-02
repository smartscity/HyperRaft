# 04.14 hyperraft-discovery

## Responsibility

Owns transport-independent Node discovery: `NodeId -> Node -> Endpoint`. It returns the Core `Node`, `NodeId`, and `Endpoint` types.

## Package Layout

```text
io.hyperraft.discovery
├── NodeDiscovery
└── ConfigNodeDiscovery
```

## Boundary

Does not contain:

```text
GroupId -> Leader routing
LeaderLocator
Transport implementation
Consensus logic
Membership logic
Registry-specific SDK implementation
```

Client's `LeaderLocator` owns `GroupId -> Leader Endpoint` lookup. Runtime uses Discovery only to resolve member `NodeId` values to peer Endpoints; Discovery never changes Group membership or elects a Leader.

Future registry adapters belong in independent modules such as `hyperraft-discovery-nacos`, `hyperraft-discovery-etcd`, and `hyperraft-discovery-consul`. Each adapter depends on `hyperraft-discovery`, `hyperraft-core`, and its own registry SDK; none is implemented in this version.

## Dependencies

```text
hyperraft-discovery
├── hyperraft-core
└── hyperraft-tools
```

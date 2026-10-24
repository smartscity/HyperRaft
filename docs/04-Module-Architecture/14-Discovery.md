# 04.14 hyperraft-discovery

## Responsibility

Owns transport-independent Cluster/Node topology discovery. Its Registry reuses Core `ClusterId`, `Node`, `NodeId`, and `Endpoint` types.

## Package Layout

```text
io.hyperraft.discovery
├── HyperRaftDiscovery
└── Registry
```

## Boundary

Does not contain:

```text
GroupId -> Cluster assignment or Leader routing
Replica role decisions
Live connection handles
Transport implementation
Consensus logic
Membership logic
Registry-specific SDK implementation
```

The Registry records Cluster/Node membership, Node addresses, and Node Transport provider names. It excludes Group assignments and Replica roles. Client's internal `ClientRouter` owns bounded Group-local Leader hints and bootstrap selection; its one Aeron Client channel owns the active endpoint, while ClientSession owns the poller lifecycle. Server assembly resolves effective participant `NodeId` values to peer Endpoints and supplies Runtime topology; Discovery never changes Group membership or elects a Leader.

Future registry adapters belong in independent modules such as `hyperraft-discovery-nacos`, `hyperraft-discovery-etcd`, and `hyperraft-discovery-consul`. Each adapter depends on `hyperraft-discovery`, `hyperraft-core`, and its own registry SDK; none is implemented in this version.

## Dependencies

```text
hyperraft-discovery
└── hyperraft-core
```


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.14 hyperraft-discovery

## Responsibility

Owns transport-independent Cluster/Node topology discovery. Its Registry reuses Core `ClusterId`, `Node`, `NodeId`, and `Endpoint` types.

## Package Layout

```text
io.hyperraft.discovery
├── HyperRaftDiscovery
└── Registry
```

## Boundary

Does not contain:

```text
GroupId -> Cluster assignment or Leader routing
Replica role decisions
Live connection handles
Transport implementation
Consensus logic
Membership logic
Registry-specific SDK implementation
```

The Registry records Cluster/Node membership, Node addresses, and Node Transport provider names. It excludes dynamic Group assignments and Replica roles. Client's internal `ClientRouter` owns dynamic Group routing state; its `ConnectionManager` owns active connection caching and lifecycle. Runtime uses Registry only to resolve effective participant `NodeId` values to peer Endpoints; Discovery never changes Group membership or elects a Leader.

Future registry adapters belong in independent modules such as `hyperraft-discovery-nacos`, `hyperraft-discovery-etcd`, and `hyperraft-discovery-consul`. Each adapter depends on `hyperraft-discovery`, `hyperraft-core`, and its own registry SDK; none is implemented in this version.

## Dependencies

```text
hyperraft-discovery
├── hyperraft-core
└── hyperraft-tools
```

</details>

# HyperRaft Package Architecture

Modules: hyperraft-api, hyperraft-core, hyperraft-cluster, hyperraft-codec, hyperraft-storage, hyperraft-transport.

Dependencies:
cluster/runtime → core/codec/storage/transport.
storage → codec.
transport → codec.
core must not depend on codec, cluster, storage implementation or transport implementation.

Package follows semantic owner, not caller or technology.
Queue use does not imply queue ownership; Buffer use does not imply buffer ownership.
Detailed package tree is frozen only after Domain/Class design is closed.

## Managed State Ownership

`StateMachine` belongs to the application API boundary.

`ManagedState` belongs to the HyperRaft state-management boundary.

Snapshot, Recovery, Codec, and Storage remain platform responsibilities.

Advanced ManagedState implementations use an explicit extension boundary rather than exposing internal Storage or Runtime packages to ordinary applications.


## Discovery Ownership

Node identity belongs to the Raft/cluster domain.

Endpoint is a network-address value object.

NodeDiscovery is an SPI at the Runtime / Transport boundary.

Recommended ownership:

```text
api / spi
└── NodeDiscovery

core / cluster domain
├── NodeId
└── Node

transport
└── Endpoint

runtime
└── StaticNodeDiscovery
```

The exact Java package names may be finalized with the package tree, but the dependency rule is fixed:

- Core does not depend on Nacos, ZooKeeper, etcd, Consul, or another registry client.
- Registry-specific adapters remain outside Core.
- Discovery does not depend on or mutate Group membership.

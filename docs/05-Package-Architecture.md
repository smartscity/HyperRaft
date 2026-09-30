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

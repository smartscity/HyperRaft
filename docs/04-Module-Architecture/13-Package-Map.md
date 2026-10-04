# 04.13 HyperRaft Package Map

## Responsibility

Defines the canonical Gradle module, Java package, and dependency mapping.

## Package Layout

```text
hyperraft-tools            -> io.hyperraft.tools
hyperraft-core             -> io.hyperraft.core
hyperraft-discovery        -> io.hyperraft.discovery
hyperraft-consensus        -> io.hyperraft.consensus
hyperraft-replication      -> io.hyperraft.replication
hyperraft-storage          -> io.hyperraft.storage
hyperraft-transport        -> io.hyperraft.transport
hyperraft-transport-aeron  -> io.hyperraft.transport.aeron
hyperraft-runtime          -> io.hyperraft.runtime
hyperraft-client           -> io.hyperraft.client
hyperraft-server           -> io.hyperraft.server
hyperraft-observability    -> io.hyperraft.observability
hyperraft-control-plane    -> io.hyperraft.control
hyperraft-spring-boot-starter -> io.hyperraft.spring.boot
```

## Boundary

Package ownership follows module ownership.

Do not create generic dumping packages such as:

```text
common
misc
helper
util
manager
impl
dto
```

unless there is a specific architectural reason.

## Dependencies

```text
hyperraft-tools

hyperraft-core
├── hyperraft-tools
└── JDK

hyperraft-discovery
├── hyperraft-core
└── hyperraft-tools

hyperraft-observability
├── hyperraft-core
└── hyperraft-tools

hyperraft-consensus
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability

hyperraft-storage
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability

hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
└── hyperraft-observability

hyperraft-transport-aeron
├── hyperraft-transport
├── hyperraft-core
├── hyperraft-tools
├── hyperraft-observability
└── Aeron

hyperraft-replication
├── hyperraft-core
├── hyperraft-consensus
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability

hyperraft-runtime
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-consensus
├── hyperraft-replication
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-tools
└── hyperraft-observability

hyperraft-client
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-transport
└── hyperraft-tools

hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-runtime
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── hyperraft-tools

hyperraft-control-plane
├── hyperraft-client
├── hyperraft-core
└── hyperraft-tools

hyperraft-spring-boot-starter
├── hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── Spring Boot / Micrometer
```

No circular Gradle-module dependency is allowed.

The independent `hyperraft-mgt` frontend is not a Gradle module. Its browser
bundle depends only on the versioned Control Admin API through a same-origin
proxy; no Java module depends on the frontend. See [18-MGT.md](18-MGT.md).

`hyperraft-discovery` owns only the `HyperRaftDiscovery`/`Registry` topology contract and continues to depend on Core/Tools only. `ClientRouter` and `ConnectionManager` are internal to `hyperraft-client`; the shared `Connection` contract belongs to `hyperraft-transport.connection`, and physical channels stay in the selected Transport implementation. No Client or Transport dependency is added to Discovery, and Runtime/Server still resolve effective peer NodeIds without importing Client.

`hyperraft-storage` owns the fixed first-version `io.hyperraft.storage.config.StorageConfig` and segmented-file implementation. Server / Runtime assemble storage directly; no separate storage selection module participates in this dependency map.

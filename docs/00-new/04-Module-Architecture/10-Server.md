# 04.10 hyperraft-server

## Responsibility

Embeddable HyperRaft Server entry point and module assembly.

## Package Layout

```text
io.hyperraft.server
├── HyperRaftServer
│
├── config
│   └── ServerConfig
│
└── application
    ├── ApplicationDefinition
    ├── StateMachineFactory
    └── StateMachineBinding
```

## Boundary

Does not contain:

```text
Consensus implementation
Replication implementation
Storage implementation
Transport-specific implementation
Runtime Flow / Coordinator implementation
Request / Response definitions
```

`HyperRaftServer` is the single Server entry point and is responsible for:

```text
create
start
stop
close
module assembly
application binding
```

Server communication uses the shared protocol envelopes:

```text
Request<T>
Response<T>
```

Transport implementations are loaded through `hyperraft-transport` SPI.

`ServerConfig` carries the local Core `Node`, shared `io.hyperraft.discovery.NodeDiscovery` for peer addresses, `TransportConfig`, and storage `StorageConfig`. Server selects the provider named by `TransportConfig.provider()`, requires `supports(config)`, then calls `createServer`; Runtime resolves replication peers through Discovery. No dependency on Client is required.

## Dependencies

```text
hyperraft-server
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-runtime
├── hyperraft-storage
├── hyperraft-transport
├── hyperraft-observability
└── hyperraft-tools
```

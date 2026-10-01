# Server Startup Flow

## Goal

Validate complete Server bootstrap and local resource initialization.

```mermaid
sequenceDiagram
    participant APP as Application
    participant S as HyperRaftServer
    participant C as ServerConfig
    participant D as NodeDiscovery (hyperraft-discovery)
    participant TP as TransportProvider
    participant TS as TransportServer
    participant ST as Storage
    participant OBS as Observability
    participant RT as Runtime
    participant RR as ReplicaRuntime

    APP->>S: create(config, application)
    S->>C: read ClusterId / Node / configs
    S->>D: initialize discovery
    S->>TP: select provider
    S->>TP: createServer(node.endpoint, transportConfig)
    TP-->>S: TransportServer
    S->>ST: initialize Log/Metadata/Snapshot storage
    S->>OBS: initialize metrics exporter
    S->>RT: create runtime
    RT->>RR: recover or create local replicas
    RR-->>RT: ready
    S->>TS: start()
    S->>OBS: start()
    S-->>APP: RUNNING
```

## Key Invariants

- TransportServer must receive the local `Endpoint`.
- Runtime starts after required local storage is available.
- `io.hyperraft.discovery.NodeDiscovery` is available to Server and Runtime before peer communication; Runtime resolves peer `NodeId -> Node -> Endpoint` without calling `HyperRaftClient`.

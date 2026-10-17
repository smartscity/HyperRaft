# Server Shutdown Flow

## Goal

Define graceful Server shutdown.

```mermaid
sequenceDiagram
    participant APP as Application
    participant S as HyperRaftServer
    participant RT as Runtime
    participant SK as SinkRuntime
    participant ST as Storage
    participant RPC as RpcServer
    participant T as TransportServer
    participant O as Observability

    APP->>S: stop()
    S->>RPC: stop admitting new RPC requests
    S->>SK: stop new intake / drain
    S->>ST: finish required sync
    S->>RT: stop runtime
    S->>RPC: close pending RPC work
    RPC->>T: stop() and close accepted Connections
    S->>ST: close
    S->>O: stop()
    S-->>APP: STOPPED
```

`StorageConfig` determines the append-time sync behavior. Shutdown finishes required storage synchronization and closes the existing `LogStorage`, `MetadataStorage`, and `SnapshotStorage` directly.
`RpcServer` owns the accept/receive loops and closes them before Transport resources are released. `TransportServer.stop()` fails pending accepts; each `Connection.close()` fails pending sends and receives. No accepted RPC remains silently unfinished.

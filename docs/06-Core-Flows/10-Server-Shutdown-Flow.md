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
    participant T as TransportServer
    participant O as Observability

    APP->>S: stop()
    S->>T: stop accepting new requests
    S->>SK: stop new intake / drain
    S->>ST: finish required sync
    S->>RT: stop runtime
    S->>T: stop()
    S->>ST: close
    S->>O: stop()
    S-->>APP: STOPPED
```

`StorageConfig` determines the append-time sync behavior. Shutdown finishes required storage synchronization and closes the existing `LogStorage`, `MetadataStorage`, and `SnapshotStorage` directly.

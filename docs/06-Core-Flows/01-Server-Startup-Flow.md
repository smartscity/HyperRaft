# Server Startup Flow

## Goal

Validate complete Server bootstrap and local resource initialization.

---

## 1. Bootstrap Inputs

```mermaid
sequenceDiagram
    participant AD as ApplicationDefinition
    participant S as HyperRaftServer
    participant C as ServerConfig
    participant SMF as StateMachineFactory

    AD->>S: create(config, applicationDefinition)

    S->>C: read ClusterId / Node / StorageConfig / TransportConfig
    S->>AD: stateMachineFactory()
    AD-->>S: shared StateMachineFactory
```

### Validate

- `ApplicationDefinition` is the application-side input to `HyperRaftServer.create(...)`.
- There is no separate `Application` domain type.
- One shared `StateMachineFactory` is used to create Group-local StateMachine instances.

---

## 2. Discovery And Transport Initialization

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant C as ServerConfig
    participant D as NodeDiscovery
    participant TP as TransportProvider
    participant TS as TransportServer

    S->>D: initialize discovery
    S->>TP: select TransportProvider by TransportConfig.provider()
    S->>C: read node.endpoint
    S->>TP: createServer(node.endpoint, concreteTransportConfig)
    TP-->>S: TransportServer
```

### Validate

- `NodeDiscovery` is available before peer communication.
- `TransportServer` receives the local `Node.endpoint`.
- Only one Transport provider is selected for the Server process.
- Runtime resolves peer `NodeId -> Node -> Endpoint` through `NodeDiscovery`, never through `HyperRaftClient`.

---

## 3. Storage And Observability Initialization

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant C as ServerConfig
    participant LS as LogStorage
    participant MS as MetadataStorage
    participant SS as SnapshotStorage
    participant OBS as Observability

    S->>C: read StorageConfig
    S->>LS: initialize segmented-file LogStorage
    S->>MS: initialize MetadataStorage
    S->>SS: initialize SnapshotStorage
    S->>OBS: initialize metrics exporter
```

### Validate

- `StorageConfig` directly initializes the first-version storage implementation.
- Storage provider selection is not part of startup.
- `LogStorage`, `MetadataStorage`, and `SnapshotStorage` are available before Replica recovery.
- Observability is initialized before the Server enters RUNNING state.

---

## 4. Local Replica And StateMachine Creation

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant AD as ApplicationDefinition
    participant SMF as StateMachineFactory
    participant RT as Runtime
    participant RR as ReplicaRuntime

    loop each local Group / Replica
        S->>AD: stateMachineFactory()
        AD-->>S: shared StateMachineFactory

        S->>SMF: create(groupId)
        SMF-->>S: distinct StateMachine instance

        S->>S: verify non-null / non-reused instance
        S->>RT: create local Replica with StateMachine
        RT->>RR: recover local Replica
        RR-->>RT: ready
    end
```

### Validate

- One distinct `StateMachine` instance is created per local Group / Replica.
- Each StateMachine owns private `ApplicationState` / MemoryDB.
- Mutable StateMachine instances are never shared across Groups.
- Null or reused StateMachine instances fail startup for the affected Group.
- Recovery occurs only after the Group-local StateMachine exists.

---

## 5. Start Server

```mermaid
sequenceDiagram
    participant S as HyperRaftServer
    participant RT as Runtime
    participant TS as TransportServer
    participant OBS as Observability

    S->>RT: verify all local Replicas ready
    S->>TS: start()
    S->>OBS: start()
    S->>S: state = RUNNING
```

### Validate

- Runtime starts only after required local resources are initialized.
- All required local Replicas must reach the ready state before normal traffic is accepted.
- Transport starts only after Runtime initialization and local recovery are complete.
- Server enters `RUNNING` only after Transport and Observability are started.

---

## Startup Order

```text
ApplicationDefinition + ServerConfig
    ↓
NodeDiscovery + TransportProvider
    ↓
Storage + Observability
    ↓
StateMachineFactory
    ↓
Local Replica creation / recovery
    ↓
Transport start
    ↓
Server RUNNING
```

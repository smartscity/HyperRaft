# Node Discovery Classes

This document is the Source of Truth for Node discovery class responsibilities.

## Boundary

`NodeDiscovery` has one responsibility:

```text
NodeId → Endpoint
```

Discovery resolves identity to network location. It does not own Raft membership, placement, leadership, or routing policy.

## Class Model

```mermaid
classDiagram
    class NodeDiscovery {
        <<interface>>
        +resolve(NodeId) Endpoint
    }
    class ConfigNodeDiscovery {
        +resolve(NodeId) Endpoint
    }
    class Endpoint
    class NodeId
    ConfigNodeDiscovery ..|> NodeDiscovery
    NodeDiscovery --> NodeId
    NodeDiscovery --> Endpoint
```

## NodeDiscovery SPI

```java
interface NodeDiscovery {
    Endpoint resolve(NodeId nodeId);
}
```

## Default Implementation

`ConfigNodeDiscovery` is the default implementation. It loads an immutable `NodeId → Endpoint` mapping from HyperRaft static configuration.

```yaml
hyperraft:
  cluster:
    nodes:
      - node-id: 1
        host: 10.0.0.1
        port: 7001
      - node-id: 2
        host: 10.0.0.2
        port: 7001
```

## Extension

Registry-backed implementations may be provided as external adapters through the SPI.

```text
NodeDiscovery
├── ConfigNodeDiscovery       default
├── NacosNodeDiscovery        optional adapter
├── EtcdNodeDiscovery         optional adapter
├── ZooKeeperNodeDiscovery    optional adapter
└── CustomNodeDiscovery       optional adapter
```

These names express extension direction, not mandatory modules.

## Rules

Discovery must not determine Leader, Placement, voters/learners, or mutate `Group.Configuration`. Registry liveness never directly changes Raft membership.

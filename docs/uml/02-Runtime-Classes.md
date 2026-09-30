# Runtime Classes UML

```mermaid
classDiagram
 class ReplicaAgent
 class StateAgent
 class StorageAgent
 class SnapshotAgent
 class AsyncSinkAgent
 class ArchiveAgent
 class Replica
 class StateMachine
 class ManagedState
 class Storage
 class Transport
 class Sink
 ReplicaAgent --> Replica : owns protocol mutation
 ReplicaAgent --> StorageAgent : durability handoff
 ReplicaAgent --> StateAgent : committed work
 ReplicaAgent --> Transport : poll/send
 StateAgent --> StateMachine : executes
 StateAgent --> ManagedState : snapshot lifecycle
 StateAgent --> SnapshotAgent : stable capture
 StateAgent --> RealTimeSinkAgent : real-time event handoff
    StateAgent --> AsyncSinkAgent : async event handoff
 SnapshotAgent --> StorageAgent : persist
 SnapshotAgent --> ArchiveAgent : archive
 AsyncSinkAgent --> Sink : publish
 StorageAgent --> Storage : physical IO
```

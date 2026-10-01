# Runtime Classes UML

```mermaid
classDiagram
 class ReplicaAgent
 class StateAgent
 class StorageAgent
 class SnapshotAgent
 class RealTimeSinkAgent
 class AsyncSinkAgent
 class ArchiveAgent
 class Replica
 class StateMachine
 class Storage
 class Transport
 class EventSink
 ReplicaAgent --> Replica : owns protocol mutation
 ReplicaAgent --> StorageAgent : durability handoff
 ReplicaAgent --> StateAgent : committed work
 ReplicaAgent --> Transport : poll/send
 StateAgent --> StateMachine : owns lifecycle, Apply, Query and capture
 StateAgent --> SnapshotAgent : stable capture
 StateAgent --> RealTimeSinkAgent : real-time event handoff
 StateAgent --> AsyncSinkAgent : async event handoff
 SnapshotAgent --> StorageAgent : persist
 SnapshotAgent --> ArchiveAgent : archive
 RealTimeSinkAgent --> EventSink : deliver
 AsyncSinkAgent --> EventSink : deliver
 StorageAgent --> Storage : physical IO
```

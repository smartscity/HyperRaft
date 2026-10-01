# HyperRaft End-to-End Flows

Flows only describe **cross-component orchestration**; design rules remain in their owning architecture/protocol/SPI documents. The Control Plane request sequence is owned by `../control-plane/01-Architecture-Layering.md`, not duplicated here.

| Flow | Document |
|---|---|
| Client SDK startup / logical connect | `01-Client-Connect-Flow.md` |
| Write / commit / apply | `02-Write-Commit-Apply-Flow.md` |
| Read (v1 ReadIndex Batching) | `03-Read-Flow.md` |
| Node startup (invokes recovery) | `04-Node-Startup-Flow.md` |
| Raft election (atomic protocol flow) | `05-Election-Flow.md` |
| Planned leadership transfer | `06-Leadership-Transfer-Flow.md` |
| Local + cluster recovery | `07-Recovery-Flow.md` |
| Snapshot capture, metadata binding and persistence | [`06-Snapshot-Sequence.md`](../uml/06-Snapshot-Sequence.md), [`Snapshot LLD`](../14-Code-Level-Design/13-Snapshot-Install.md) |
| Runtime output from applied Command + Sink delivery | `08-Publish-Sink-Flow.md` |
| Shutdown and unexpected failover orchestration | `09-Shutdown-Failover-Flow.md` |

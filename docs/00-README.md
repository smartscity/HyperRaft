# HyperRaft Design Index

| Order | Design Fact | Source of Truth |
|---:|---|---|
| 01 | Product scope and capability boundary | `01-PRD.md` |
| 02 | Architecture principles and module intent | `02-TRD.md` |
| 03 | Ubiquitous language and naming | `03-Ubiquitous-Language.md` |
| 04 | Domain entities and ownership | `04-Domain-Model.md` |
| 05 | System/deployment/module architecture | `05-System-Architecture/00-README.md` |
| 06 | Class responsibilities and relationships | `06-Class-Design/00-README.md` |
| 07 | Class fields, records and value objects | `07-Data-Structures/00-README.md` |
| 08 | Runtime thread/Agent ownership, queues, lifecycle and backpressure | `08-thread-model/00-README.md` |
| 09 | Raft protocol capabilities and behavior | `09-Raft-Protocol.md` |
| 10 | Safety, durability and recovery invariants | `10-Correctness.md` |
| 11 | Hot Path and performance rules | `11-Performance.md` |
| 12 | Metrics, Prometheus export and diagnostics | `12-Observability/00-README.md` |
| 13 | Delivery phases and validation gates | `13-Delivery-Phases.md` |
| 14 | Java packages, core interfaces, algorithms and code-level implementation | `14-Code-Level-Design/00-README.md` |
| CMP | Compression capability and algorithm policy | `compression/01-Compression-Design.md` |
| CP | Control Plane architecture | `control-plane/00-README.md` |
| Flow | End-to-end flows | `flows/00-README.md` |

## Review Order

```text
PRD → TRD → Language → Domain → System Architecture
→ Class → Data Structures → Thread Model → Protocol
→ Correctness → Performance → Observability → Delivery Phases
→ Control Plane / End-to-End Flows → Code
```

## Single Source of Truth

- Control Plane layering is defined only under `control-plane/`.
- End-to-end sequencing is defined only under `flows/`.
- Flow documents reference Domain/Class/Thread concepts; they do not redefine them.
- A protocol capability does not automatically imply a class.

## Implementation Views

- System architecture: `05-System-Architecture/00-README.md`
- Class design: `06-Class-Design/00-README.md`
- Data structures: `07-Data-Structures/00-README.md`
- Thread model: `08-thread-model/00-README.md`
- UML: `uml/00-README.md`
- End-to-end flows: `flows/00-README.md`
- Compression: `compression/01-Compression-Design.md`

For write-path implementation, Thread Model, UML and Flow must agree on `matchIndex → commitIndex → appliedIndex` and `leaderCommit` propagation to Followers.

## Code-Level Design

[14-Code-Level-Design](14-Code-Level-Design/00-README.md) freezes the concrete Java/package/method view. It refines existing illustrative class signatures; semantic field owners, protocol rules and thread defaults remain in their owning documents. Read the source-alignment decisions before changing an implementation based on older illustrations.

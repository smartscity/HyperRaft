# HyperRaft Design Index

Each design fact has exactly one Source of Truth.

| Order | Design Fact | Source of Truth |
|---:|---|---|
| 01 | Product scope and capability boundary | `01-PRD.md` |
| 02 | Architecture principles and module intent | `02-TRD.md` |
| 03 | Ubiquitous language and naming | `03-Ubiquitous-Language.md` |
| 04 | Domain entities and ownership | `04-Domain-Model.md` |
| 05 | Module/package ownership and dependency direction | `05-Package-Architecture.md` |
| 06 | Class responsibilities and relationships | `06-Class-Design.md` |
| 07 | Class fields, value objects, records and persisted structures | `07-Data-Structures.md` |
| 08 | Agent/thread ownership, queues, handoff and backpressure | `08-Thread-Model.md` |
| 09 | Raft protocol capabilities and behavior | `09-Raft-Protocol.md` |
| 10 | Safety, durability and recovery invariants | `10-Correctness.md` |
| 11 | Hot Path and performance rules | `11-Performance.md` |
| 12 | Metrics, Prometheus export and diagnostics | `12-Observability.md` |
| 13 | Delivery phases, validation gates, integration tests and benchmarks | `13-Delivery-Phases.md` |

## Review Order

``` text
→ PRD
→ TRD
→ Language
→ Domain
→ Package
→ Class
→ Data Structures
→ Thread Model
→ Protocol
→ Correctness
→ Performance
→ Observability
→ Delivery Phases
→ Code
```

The order is intentional:

-   `06` answers which classes exist and why.
-   `07` answers what each frozen class contains.
-   `08` answers who owns mutation and how data crosses threads.
-   `09` answers how protocol capabilities behave.
-   `12` answers what operators can observe.
-   `13` controls when production implementation and validation code are
    allowed.

## Capability Traceability

Every production capability must eventually trace through:

``` text
Product Capability
→ Domain / Class
→ Data Structure
→ Runtime Owner
→ Protocol / Invariant
→ Metric
→ Validation Phase
```

A capability is not design-complete while a required layer is missing.

## State Model

The default application model is based on `StateMachine`,
`ManagedState`, and `Snapshot`.

Future Schema / DSL design builds on this model without exposing Raft
Log, Snapshot persistence, Recovery, Codec, or Storage mechanics to
ordinary applications.

## Rules

-   One design fact has one Source of Truth.
-   A protocol capability does not automatically imply a class.
-   A data structure is added only after its owner is justified.
-   Other documents reference the owning Source of Truth instead of
    copying it.

# HyperRaft Design Index

| Fact | Source of Truth |
|---|---|
| Product scope | `01-PRD.md` |
| Architecture principles | `02-TRD.md` |
| Terminology | `03-Ubiquitous-Language.md` |
| Domain/data ownership | `04-Domain-Model.md` |
| Package/dependency | `05-Package-Architecture.md` |
| Frozen classes | `06-Class-Design.md` |
| Agent/thread model | `07-Thread-Model.md` |
| Hot Path/performance | `08-Performance.md` |
| Correctness | `09-Correctness.md` |
| Raft protocol capabilities | `10-Raft-Protocol.md` |

Design flow: PRD → Protocol Capability → Domain → Ownership → Class → Thread → Code.

One fact has one Source of Truth. Protocol feature names must not be mechanically converted into classes.

## State Model

State-model ownership is split across:

- product/API intent → `01-PRD.md`
- terminology → `03-Ubiquitous-Language.md`
- domain ownership → `04-Domain-Model.md`
- class relationships → `06-Class-Design.md`
- runtime ownership → `07-Thread-Model.md`

The default application model is based on `StateMachine`, `ManagedState`, and `Snapshot`.

Future Schema / DSL design must build on this model without exposing Raft Log, Snapshot persistence, Recovery, Codec, or Storage mechanics to ordinary applications.

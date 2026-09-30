# HyperRaft Agent Guide

> Permanent engineering principles for every AI Agent and developer
> modifying HyperRaft.
>
> Detailed architecture belongs under `docs/`. Do not duplicate detailed
> design here.

Before modifying production code, read `docs/00-README.md` and the
relevant Source of Truth documents.

------------------------------------------------------------------------

## 1. Design Before Code

HyperRaft is design-driven.

Production code MUST implement the approved design.

If implementation requires changing domain concepts, terminology,
package ownership, class responsibilities, thread model, module
dependencies, persistence format, or wire format:

**STOP → update the owning design document → review → implement.**

Do not invent architecture while coding.

------------------------------------------------------------------------

## 2. Single Responsibility

Single Responsibility applies to classes, packages, modules, Agents, and
design documents.

Every production class must answer:

> This class exists to \_\_\_\_\_\_.

with one clear responsibility.

Strictly avoid:

-   God Class / God Object;
-   JRaft-style `NodeImpl / FSMCaller / Closure` responsibility
    accumulation;
-   dumping-ground packages;
-   multi-purpose Context objects;
-   classes coordinating unrelated Consensus / State / Snapshot /
    Storage lifecycles.

Large Class != God Class.

Do not mechanically split a coherent algorithm merely to reduce line
count. Split only at real responsibility and ownership boundaries.

------------------------------------------------------------------------

## 3. One Concept, One Name

One concept MUST have one name. One name MUST represent one concept.

Classes/interfaces/records/enums use nouns. Methods express actions.

Do not create local synonyms for concepts defined in:

`docs/03-Ubiquitous-Language.md`

------------------------------------------------------------------------

## 4. Ownership First

A class belongs to the subsystem that owns its responsibility, state,
invariant, mutation, and lifecycle.

A caller does not own everything it calls. A technology does not own
everything implemented with it.

Using Queue does not make a type part of `queue`. Using Buffer does not
make a type part of `buffer`. Consensus requesting Snapshot does not
make Snapshot part of Consensus.

Package ownership is defined only in:

`docs/05-Package-Architecture.md`

------------------------------------------------------------------------

## 5. Separation of Concerns

Keep this direction explicit:

``` text
Domain
  ↓
Runtime
  ↓
Adapter
  ↓
Codec
  ↓
Physical Representation
```

Domain objects must not absorb thread mechanics, storage implementation,
transport implementation, binary layout, file format, or queue layout.

Performance optimization must not destroy these boundaries.

------------------------------------------------------------------------

## 6. Keep Core Small

Core contains Raft domain semantics and protocol algorithms.

Runtime execution, Agent, Queue, IO, Storage, Transport and physical
encoding stay outside Core.

Do not leak infrastructure into Core for implementation convenience.

Core architecture is defined in:

`docs/02-TRD.md`

------------------------------------------------------------------------

## 7. Prefer Composition

Prefer focused collaborators with explicit ownership.

Use interfaces only when real abstraction or polymorphism exists. Use
design patterns only when they simplify a real architectural
relationship.

Do not create abstractions merely to demonstrate a pattern.

Avoid vague production types such as:

`Manager / Helper / Utils / Common / Misc / Processor`

unless the term precisely represents an approved responsibility.

`Context` is allowed only when it represents a deliberately designed
capability boundary, never as a parameter or state dumping ground.

------------------------------------------------------------------------

## 8. No Speculative Production Code

Do not implement features because they may be useful later.

Every production type must have a current runtime owner, public API
contract, SPI purpose, or explicitly approved tool/admin use.

Otherwise delete it or leave it in design documentation until needed.

------------------------------------------------------------------------

## 9. Agent Runtime Model

Runtime execution units follow the approved Aeron-style `Agent` model.

Do not create parallel runtime terminology such as:

`Lane / Loop / Processor / Worker`

unless the thread-model design explicitly defines a genuinely different
concept.

Detailed runtime ownership is defined in:

`docs/07-Thread-Model.md`

------------------------------------------------------------------------

## 10. Performance Discipline

HyperRaft is latency-sensitive.

Hot Path implementation must preserve domain boundaries, correctness,
ownership, and readability.

Detailed Hot Path rules are defined only in:

`docs/08-Performance.md`

------------------------------------------------------------------------

## 11. Correctness Is Non-Negotiable

Never trade Raft Safety, Durability or Recovery correctness for cleaner
code, easier implementation, lower latency, or compatibility shortcuts.

Correctness invariants are defined only in:

`docs/09-Correctness.md`

------------------------------------------------------------------------

## 12. Keep Public Surface Small

Default to the narrowest visibility.

Public API must represent intentional user-facing contracts.

Do not make production types or methods public merely for testing,
convenience, or possible future use.

Prefer package-private implementation details.

------------------------------------------------------------------------

## 13. No Compatibility Garbage

Before 1.0, do not preserve obsolete internal models unless
compatibility is explicitly required.

Avoid legacy overloads, deprecated bridges, duplicate old/new APIs, and
compatibility wrappers.

When a design is replaced, replace it cleanly.

Persistence and wire compatibility changes must be explicitly designed.

------------------------------------------------------------------------

## 14. Forbidden Architecture Patterns

Do not introduce:

-   God Class / God Object;
-   `NodeImpl / FSMCaller / Closure`-style central objects;
-   one thread or thread pool per Group;
-   RocksDB as the default Raft Log;
-   Protobuf/DTO object materialization on the Hot Path;
-   `Manager / Helper / Utils / Common` dumping-ground classes;
-   unbounded queues;
-   hidden asynchronous execution;
-   generic Context bags;
-   speculative abstractions;
-   architecture created only to satisfy a design pattern;
-   multiple runtime concepts for the same responsibility;
-   physical Buffer/Layout concepts leaking through domain layers.

------------------------------------------------------------------------

## 15. Documentation Has Ownership

Design documents also follow Single Responsibility.

Each architectural fact has exactly one Source of Truth.

The ownership map is defined in:

`docs/00-README.md`

Do not duplicate package trees, terminology tables, class definitions,
thread models, performance rules, or correctness invariants across
documents.

Reference the owning document instead.

------------------------------------------------------------------------

## 16. Automation Over Memory

Rules that can be verified automatically should become build checks.

Prefer architecture tests, Checkstyle/static analysis, formatting
checks, correctness tests, and compatibility tests over relying on
reviewers or Agents to remember rules.

When review discovers a reusable architecture rule, add an automated
guard where practical.

------------------------------------------------------------------------

## 17. Definition of Done

Before reporting production work complete:

1.  Verify implementation matches approved design.
2.  Verify terminology and ownership.
3.  Verify each changed class still has one primary responsibility.
4.  Verify no God Class/God Object was introduced.
5.  Verify no speculative or dead production code was introduced.
6.  Verify no unnecessary public API was introduced.
7.  Verify Hot Path impact where applicable.
8.  Run architecture checks.
9.  Run relevant correctness tests.
10. Run formatting/static checks.
11. Update the owning design document if architecture changed.

Never disable tests, weaken assertions, or restore obsolete APIs merely
to make the build pass.

------------------------------------------------------------------------

## 18. Source of Truth

Start with:

`docs/00-README.md`

It defines which document owns each part of the HyperRaft design.

When documents, tests and implementation disagree:

> Stop. Resolve the Source of Truth first. Then change the code.

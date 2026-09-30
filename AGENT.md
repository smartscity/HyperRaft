# HyperRaft Agent Guide

Before modifying production code, read `docs/00-README.md` and the relevant Source of Truth.

This file defines permanent AI engineering rules. Detailed architecture, implementation contracts, invariants and tests belong to their respective documents.

## 1. Permanent Principles

1. Design Before Code.
2. Single Responsibility applies to class, package, module, Agent and document.
3. One Concept, One Name.
4. Ownership First.
5. Separate Domain / Runtime / Adapter / Codec / Physical Representation.
6. Keep Core small and infrastructure-free.
7. Prefer composition; use patterns only for real responsibilities.
8. No speculative production code.
9. Avoid God Class / God Object and dumping-ground packages.
10. Runtime execution units follow the approved Agent model.
11. Correctness is non-negotiable.
12. Performance optimization must not destroy domain boundaries.
13. Keep public surface minimal.
14. Automate reusable architecture rules where practical.
15. One design fact has one Source of Truth.
16. Protocol capability does not imply a class.

## 2. Forbidden

- NodeImpl / FSMCaller / Closure style God Class.
- One thread or thread pool per Group.
- Manager / Helper / Utils / Common dumping grounds.
- Generic Context bags.
- Lane / Loop / Processor / Worker as Agent synonyms.
- Generic Plan / Output / Action God objects.
- Physical Buffer/Layout leaking into Domain.
- Speculative abstractions.
- Compatibility garbage before 1.0 unless explicitly required.
- Blocking I/O inside Hot Path Agents.
- Unbounded queues or uncontrolled thread creation.
- Silent loss of correctness-critical work.
- Modifying Raft protocol semantics without updating the authoritative design.
- Claiming tests passed without executing them.

## 3. Source of Truth

Before implementing a feature:

1. Locate its authoritative design document.
2. Identify its owning module and Agent.
3. Review relevant data structures, Flow and UML.
4. Identify applicable correctness invariants.
5. Identify required tests and acceptance criteria.

Never duplicate authoritative definitions across documents.

If documents conflict, report the conflict before implementation.

If a required contract is missing, document the gap rather than inventing protocol behavior.

## 4. Implementation Rules

### Architecture

Respect approved module boundaries and dependency directions.

Each class, interface and Agent must have one clearly defined responsibility.

Cross-Agent communication must follow the approved ownership and handoff model.

### Concurrency

Respect Agent single-writer ownership.

Use centralized thread and thread-pool creation.

Use bounded queues and explicitly defined backpressure policies.

Never block a Hot Path Agent waiting for another Agent, storage operation or external system.

### Correctness

Preserve Raft safety, durability and deterministic execution requirements.

Never weaken correctness guarantees to improve benchmark results.

Handle failures, timeouts, cancellation, leadership changes and resource exhaustion explicitly.

### Testing

Every implementation must include tests appropriate to its responsibilities.

Protocol and concurrent implementations require failure-path and boundary-condition testing.

Use deterministic scheduling and controllable dependencies where practical.

## 5. Implementation Workflow

Follow this sequence:

Design → Source of Truth → Implementation Contract → Invariants → Implement → Test → Architecture Check → Review.

If the design must change:

STOP → Identify owning document → Record proposed change → Obtain required review → Update design → Implement.

Do not silently resolve architectural conflicts by changing production code.

## 6. Delivery Gate

A development task is complete only when:

1. The implementation conforms to its authoritative design.
2. Module dependencies and ownership constraints are respected.
3. Applicable correctness tests pass.
4. Relevant failure and boundary conditions are tested.
5. Required architecture checks pass.
6. No unauthorized protocol or architectural changes remain.
7. Documentation is synchronized with the implementation.

Performance-sensitive changes additionally require benchmark evidence against an appropriate baseline.

A test passing does not constitute proof of complete protocol correctness.

## 7. Delivery Report

For every completed task, report:

- Implemented functionality and changed files.
- Referenced authoritative design.
- Applicable invariants and their verification.
- Tests executed and actual results.
- Architecture or performance implications.
- Remaining risks, limitations and unresolved issues.

Clearly distinguish verified results from assumptions.

Never claim completion when mandatory acceptance criteria remain unmet.
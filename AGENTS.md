# HyperRaft Agent Guide

> Repository-wide instructions for Codex and other coding agents. Keep this file short and enforceable. **Design facts live in their owning documents, not here.**

Before changing production code or tests, read `docs/00-README.md`, the relevant Source of Truth, and the current phase's construction plan. If a referenced file has moved, locate its current equivalent from the documentation index; do not assume an obsolete path is authoritative.

## 1. Permanent Principles

1. **Design Before Code.** Implementation follows an approved design, not the reverse.
2. **Single Responsibility** applies to class, package, module, Agent, and document.
3. **One Concept, One Name.** Use explicit domain terms; avoid synonyms for the same role.
4. **Ownership First.** Every mutable state, buffer, task, and completion has an identifiable owner.
5. Separate **Domain / Runtime / Adapter / Codec / Physical Representation**.
6. Keep **Core small and infrastructure-free**.
7. Prefer composition; use design patterns only for real responsibilities.
8. No speculative production code.
9. Avoid God Class / God Object and dumping-ground packages.
10. Runtime execution units follow the approved Agent model.
11. Correctness is non-negotiable.
12. Performance optimizations must not destroy domain boundaries or safety.
13. Keep the public API minimal and user-oriented.
14. Automate reusable architecture rules where practical.
15. **One design fact has one Source of Truth.** Other documents link to it.
16. Protocol capability does not automatically justify a new class, Agent, or thread.

## 2. Forbidden

- `NodeImpl` / `FSMCaller` / `Closure`-style God Classes or their equivalents under different names.
- One thread or thread pool per Group; unmanaged `new Thread`, executors, or unbounded queues.
- `Manager` / `Helper` / `Utils` / `Common` dumping grounds; generic `Context` bags.
- `Lane` / `Loop` / `Processor` / `Worker` as unnecessary Agent synonyms.
- Generic `Plan` / `Output` / `Action` God objects.
- Physical Buffer/Layout types leaking into the Domain model.
- Blocking disk/network I/O or blocking cross-Agent waits inside Hot Path Agents.
- Silent dropping of admitted correctness-critical work or completion notifications.
- Network calls, wall-clock reads, or randomness inside deterministic StateMachine apply, unless captured as approved deterministic input.
- Direct mutations of another Agent's owned state, including bypassing StateAgent to change Application State.
- Treating a successful append ACK as proof of commit, commit as proof of apply, or apply as proof of Sink delivery.
- Speculative abstractions or pre-1.0 compatibility layers without an explicit requirement.
- Changing consensus, persistence, replay, or client-visible guarantees to make tests or benchmarks pass.
- Claiming a build, test, benchmark, rendering check, or acceptance criterion passed without running it.

## 3. Sources of Truth and Change Scope

1. Use `docs/00-README.md` to find the authoritative document for the requested capability; then consult only its relevant supporting data structures, class design, flows/UML, thread model, and phase plan.
2. **Never copy authoritative field schemas or algorithms** into another document; link to their owners. Flows/UML explain interactions, not competing protocols.
3. Treat architecture diagrams as navigation; resolve detailed behavior using the owning protocol, API, data-structure, and execution design.
4. Change the smallest coherent set of code and documents needed by the task. Do not reorganize unrelated modules or add documents merely to restate this guide.
5. A missing design decision or contradiction affecting safety, module ownership, public API, or wire/persistence compatibility is a **design blocker**: stop that part, identify the conflicting sources and proposed resolution, and request a decision. Continue independent, unblocked work when possible.
6. An explicitly approved design change is documented in its owning file **before** implementation; update affected references and tests together. Do not silently choose a design by writing code.

## 4. Implementation Execution

For each bounded task:

1. **Read** the relevant design and construction-stage acceptance criteria.
2. **Trace** the public interface, module boundaries, data ownership, lifecycle, async handoffs, failure paths, and applicable protocol invariants.
3. **Implement** only the approved behavior using existing naming, components, central thread/resource creation, bounded queues, and Buffer ownership rules.
4. **Test** normal, boundary, overload, cancellation, shutdown, and relevant fault paths; use deterministic scheduling, controllable time, and simulated network/storage where practical.
5. **Check** architecture, dependencies, API surface, reproducibility, and documentation consistency; run relevant build and tests.
6. **Report** exact evidence and any remaining limitations.

Do not introduce a new module, Agent, dedicated thread/pool, protocol type, public API, or persistent format without an explicit need supported by the owning design. Use existing facilities when their ownership and performance characteristics fit.

## 5. HyperRaft Safety and Performance Gates

- Raft decisions are **per Group**. Node discovery maps `NodeId` to Endpoint; it cannot grant votes or mutate membership. Quorum/election/commit logic uses the applicable effective Group membership and the authoritative Raft protocol.
- Consensus state belongs to its ReplicaAgent; application state and ordered apply/query execution belong to StateAgent; storage I/O belongs to StorageAgent. Cross-Agent exchanges are asynchronous, bounded, and ownership-safe.
- Client-visible success must follow the specific API's commit/apply contract. Handle ambiguous completion after timeout or leadership change without claiming a request was rolled back.
- Linearizable reads use the approved ReadIndex barrier and wait asynchronously for `appliedIndex`. **ReadIndex Batching is v1 scope**; compatible reads share only valid, fresh Group/term/policy barriers, and queue/deadline/leadership changes have defined behavior.
- Deterministic events are collected during committed apply; external Sink delivery runs outside the deterministic path. Durable/reconstructible event sources, event positions, downstream idempotency, and contiguous recoverable Sink cursors follow their owning design.
- Snapshot, WAL, recovery, and membership transitions must preserve their verified durability and safety boundaries; uncertain or corrupt state must not be admitted to service merely to improve availability.
- Before accepting work, account for all bounded downstream work/completion credits. Apply the documented overload policy; never block a Hot Path Agent or lose an accepted completion. Use the approved centralized thread/resource facility and the current `08-thread-model` defaults, not ad hoc constants.
- Treat initial queue sizes, batch sizes, and other tuning values as **benchmarked baselines to validate**, not evidence that HyperRaft outperforms JRaft.

## 6. Verification and Delivery

A task is **done** only when its applicable design/phase acceptance criteria are met and evidence is available:

- Changed code and tests conform to ownership, dependencies, and established interface/algorithm designs.
- Relevant unit, deterministic concurrency, integration, and fault-injection checks have been executed; identify tests not executed and why.
- Safety-sensitive changes have explicit negative/failure-path coverage. Performance claims require comparable benchmark measurements, including latency tails and resource utilization.
- Documentation references and diagrams affected by the change are updated; validate Mermaid rendering when editing Mermaid if the renderer is available, otherwise explicitly mark it unverified.
- No unauthorized architecture or protocol change is hidden in an implementation.

**Final task report (concise):** scope and changed files; authoritative design referenced; tests/checks actually run and results; relevant safety/performance evidence; unresolved risks or design blockers. Distinguish a passing test from proof of full protocol correctness. Never invent evidence.

## 7. Working Rule

**Read Design → Find Source of Truth → Implement → Verify Correctness → Check Architecture → Review → Report.**

If approved design needs to change: **STOP affected implementation → identify owning document and impact → obtain decision → update the Source of Truth → implement and verify.**

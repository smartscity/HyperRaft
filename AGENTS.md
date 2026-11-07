# HyperRaft Agent Guide

> Repository-wide mandatory instructions for Codex and other coding agents.
>
> Keep this file short, stable, and enforceable. Detailed engineering rules live in `docs/engineering/`; detailed design facts live in their owning design documents.

## Current Scope: Frozen v1.0 Architecture including S1/S2

On 2026-10-20 the user approved the current S1/S2 detailed design and authorized
consistency review, sequential implementation, actual validation and local
commits. The delivered scope includes S1 replica-state display, S1 one-attempt
manual leadership transfer/recovery, and S2 bound Rebalance plans and durable governed execution.
Handoff and progress:
`docs/05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md`.
This approval supersedes historical IN_REVIEW/no-code markers only for S1/S2.
New Group creation, multi-AZ/DR implementation, approval workflow and Control
multi-instance HA remain deferred. Preserve the Apple-like theme and Raft ownership. Service
release remains manual; DR traffic handoff does not authorize deployment.
On 2026-10-23 the user explicitly approved Architecture Freeze for code baseline
`f346f0e`, as recorded in
`docs/engineering/v1.0-Architecture-Freeze-Review.md` (FROZEN).
Preserve its F-01 through F-09 scope, C-01 through C-06 compatibility commitments
and R-01 through R-09 limits. Breaking contract changes require a documented
DESIGN_CHANGE_REQUIRED review and explicit approval; compatible fixes/refactors
remain subject to the engineering and validation gates below. Pushes, tags,
releases and deployment are not authorized by this freeze.

The phase explicitly forbids running benchmarks. Do not infer permission to add unrelated future capabilities from the Observability design.

The 2026-10-24 follow-up authorizes reviewing and completing the uncommitted
continuous Benchmark platform, correctness tests, a separate commit and GitHub
Actions testing on a test branch. Timed Benchmark execution remains NOT RUN;
the request does not authorize merge, tag, release or deployment. Scope:
`docs/engineering/Benchmark-Platform.md`.

The 2026-10-25 write-path follow-up explicitly authorizes bounded append batching,
Leader/Follower bulk persistence, safe disk/replication overlap, optional COW result
replication, an account example, fault tests, timed comparisons, documentation and
local commits. Keep durability and commit/apply success semantics. Scope and evidence:
`docs/engineering/Write-Batching-Implementation-2026-10-25.md`. This task authorization
supersedes the historical benchmark exclusion above, not release/deployment gates.
The latest handoff assigns timed Benchmark execution and reports to the user;
the agent completes code, correctness tests and reproducible run commands.

The 2026-10-25 follow-up explicitly authorizes the hosted quick timed Benchmark
and a minimal SOFA JRaft Counter comparison using the existing benchmark harness.
This supersedes the earlier no-Benchmark restriction only for these bounded quick
checks and adapter validation. Formal capacity, long soak and distributed/fault
comparison remain deferred. Do not reinterpret a smoke result as a performance SLA.

The 2026-10-27 follow-up prioritizes Benchmark baseline evidence before new
performance optimization, authorizes a test-branch push, PR and real Actions
correctness acceptance, and authorizes one Quick timed check within a ten-minute
execution budget. Formal dedicated/multi-machine measurements remain NOT_RUN.
Record remote evidence in `docs/benchmark/GITHUB-ACTIONS-ACCEPTANCE.md`; CI success
is not Benchmark success or a formal baseline. No merge, tag or release is authorized.

The 2026-10-27 follow-up authorizes opt-in request-stage diagnostics, Multi-Group
isolation/fault tests, test-branch/PR verification, and one additional hosted
Quick diagnostic within ten minutes. No automatic repeat or long Benchmark is
authorized. Dedicated-hardware baselines remain deferred. Scope:
`docs/engineering/Benchmark-Diagnostics-Isolation-2026-10-27.md`.

The 2026-10-29 follow-up authorizes a real Actions codec comparison and report:
RECORD/SBE over fixed Aeron plus codec-only JMH, using the existing Quick workflow
within the ten-minute execution envelope. Scope and budget:
`docs/engineering/Benchmark-Record-SBE-2026-10-29.md`. No formal baseline,
automatic repeat, merge, tag, release or deployment is implied.

---

## 1. Mandatory Reading

Before changing production code or tests, read:

1. `docs/engineering/HyperRaft Architecture & Coding Constitution.md`
2. `docs/engineering/HyperRaft Design Pattern First Policy.md`
3. the design documents directly relevant to the current task
4. the current task / phase requirements and acceptance criteria

The two engineering documents are **mandatory constraints**, not optional references.

A design appearing in `docs/` does **not** mean it belongs to the current implementation phase.

---

## 2. Documentation and Source of Truth

Select the smallest relevant document set.

```text
01-System-Architecture
    system-level architecture

02-Domain-Model
    domain concepts and relationships

03-Configuration/00-README.md
    external configuration model

04-Module-Architecture/00-README.md
    module ownership and boundaries

04-Module-Architecture/13-Package-Map.md
    canonical module/package dependency direction

05-Code-Level-Design/<module>/00-Overview.md
    module code structure

05-Code-Level-Design/<module>/*.md
    detailed class / API / data-structure design

06-Core-Flows/00-README.md
    flow index

06-Core-Flows/<relevant-flow>.md
    runtime interaction and ordering
```

Rules:

- One design fact has one owning Source of Truth.
- Module ownership and dependency direction come from `04-Module-Architecture`.
- Code-Level Design must respect Module Architecture unless explicitly revised.
- Flows explain interaction and ordering; they do not redefine owning APIs, schemas, or protocols.
- Configuration documents describe external configuration, not runtime Raft state.
- Do not duplicate authoritative algorithms or schemas into unrelated documents.
- Do not implement unrelated future capabilities merely because their design already exists.

If authoritative documents conflict on safety, ownership, public API, persistence, or wire semantics, stop the affected work and resolve the design first.

---

## 3. Core Engineering Rules

- **Design before code.**
- Identify object model, responsibilities, state ownership, lifecycle, async/thread ownership, collaboration boundaries, and pattern opportunities before implementation.
- State and the behavior protecting its invariants should normally live together.
- Runtime / Server / Coordinator classes should primarily orchestrate, not accumulate subsystem state and algorithms.
- Do not keep adding fields and methods to a class merely because related code already exists there.
- Prefer cohesive domain objects and composition over procedural accumulation.
- Use established design patterns proactively when they naturally fit. Do not wait for the user to point them out.
- Do not optimize for fewer classes or files. Optimize for high cohesion, low coupling, explicit ownership, readability, and evolvability.
- Keep Core infrastructure-free and preserve module/package dependency direction.
- Keep queues, inflight work, timers, buffers, and resource ownership bounded and explicit.
- No speculative production code or unrequested future-phase implementation.
- Correctness, Raft safety, durability, consistency, and client-visible semantics are non-negotiable.
- Never weaken architecture or protocol guarantees merely to make tests or benchmarks pass.

---

## 4. Architecture Gate

Before implementing any non-trivial change, check:

- Which object should own the new state and invariant?
- Which existing classes would gain responsibilities?
- Should a new cohesive object own the behavior instead?
- Is a raw `Map`, `Set`, `Queue`, primitive group, or boolean set hiding a domain concept?
- Is an existing lifecycle/protocol `if` or `switch` structure growing?
- Is construction or dependency assembly becoming too complex?
- Does the problem naturally fit an established pattern such as `State`, `Strategy`, `Factory`, `Builder`, `Adapter`, `Command`, or `Decorator`?

Follow the hard redesign triggers defined in `docs/engineering/`.

In particular:

- adding **3 or more related mutable fields** to an existing core class requires an ownership redesign first;
- adding the **third or later branch** for the same state/mode concept requires evaluating State / Strategy / polymorphism first;
- complex construction or excessive constructor dependencies requires evaluating Factory / Assembler / Builder.

Do not reject a suitable design pattern merely because adding fields or conditionals is faster.

---

## 5. Forbidden

Do not introduce or grow:

- God Class / God Object under any name.
- Runtime / Server / Coordinator classes that accumulate unrelated subsystem responsibilities.
- Dumping-ground `Manager`, `Helper`, `Utils`, `Common`, or generic `Context` classes.
- Large mutable state bags.
- Weakly typed queues that continuously accumulate unrelated work types.
- Raw collections used as long-lived domain models when they own invariants.
- Implicit lifecycle state represented by multiple unrelated booleans.
- Large lifecycle/protocol branches without evaluating State / Strategy / polymorphism.
- Infrastructure types leaking into Domain / Core / Consensus APIs.
- One thread or thread pool per Group.
- Unmanaged threads, executors, or unbounded queues.
- Blocking disk/network I/O on protocol hot paths.
- Direct mutation of another component's owned state.
- Silent loss of accepted correctness-critical work.
- String parsing as the long-term domain error model when typed semantics are warranted.
- Hidden consensus, persistence, wire-format, or public-API changes.
- Claims that builds, tests, benchmarks, or acceptance criteria passed without actually running them.

---

## 6. Execution and Completion Gate

For each bounded task:

1. Read the mandatory engineering rules and relevant owning design.
2. Confirm current phase scope.
3. Model objects, ownership, lifecycle, collaboration, and pattern opportunities.
4. Review architecture impact before changing production code.
5. Implement only the requested capability.
6. Prefer a new cohesive object over expanding an unrelated existing class.
7. Preserve dependency direction, protocol invariants, and bounded-resource rules.
8. Test normal, boundary, overload, shutdown, and relevant failure paths.
9. Run the applicable build and integration tests.
10. Perform the Architecture Review and Design Pattern Review defined in `docs/engineering/`.
11. Refactor structural regressions before declaring completion.

A task is **not done** merely because tests pass.

Before completion, verify that the change did not:

- add unrelated responsibilities or excessive mutable state to an existing core class;
- move state away from its natural owner;
- grow an implicit state machine or hidden domain collection;
- increase lifecycle ambiguity or cross-layer coupling;
- pollute protocol state with metrics/diagnostics concerns;
- ignore a natural design-pattern opportunity;
- mechanically split a large class without improving ownership and responsibilities.

All applicable existing tests must remain green.

Do not introduce a new module, protocol type, persistent format, public API, dedicated thread/pool, or major abstraction without a concrete need.

---

## 7. Final Report

Keep the final task report concise and factual:

```text
Scope
Changed files
Object / responsibility changes
Design patterns introduced or deliberately rejected
Tests actually executed
Build result
Safety / correctness evidence
Remaining risks or design blockers
```

Never invent evidence.

`Tests passed` and `protocol correctness proven` are not the same statement.

---

## 8. Working Rule

> **Read relevant design → Model objects and ownership → Identify pattern opportunities → Implement → Verify correctness → Architecture review → Design-pattern review → Report**

## Commit Message Convention

For this repository, completing an authorized implementation or documentation
task includes committing its changes after the applicable verification passes.
Do not stop at a clean build or a commit-message draft. Include new files and
task-owned documentation; preserve unrelated worktree and staged changes.
The user does not need to repeat the commit instruction in each session.
An explicit request to leave changes uncommitted, a read-only review, a
message-draft-only request, or unfinished/failed verification overrides this
default. Report any blocker instead of claiming completion. Pushes, tags and
releases still require their own authorization.

All Git commit messages drafted or created for this repository must follow
[Commit Message Convention](docs/engineering/Commit-Message-Convention.md)
without requiring a user reminder. This is a repository-wide rule for future
sessions, not a session-local preference.

Use an English Conventional Commit subject, concrete change bullets, aligned
capability/review and gate statuses, final build/test results, and an explicit
Benchmark status. Use verified evidence for the relevant code snapshot; never
copy example counts or mark unexecuted checks as passed.

## Implementation Conventions

- Prefer Lombok for assignment-only constructors, property accessors, and Builder boilerplate. Preserve validation, defaults, defensive copies, and API compatibility; do not add setters to owned protocol state.
- Framework-owned thread pools are created through the shared `io.hyperraft.tools.concurrent.ExecutorFactory` template and retained as individually owned `ManagedExecutor` handles. Client/Server compose their lifecycles; no pool per Group.
- Keep conventional expanded Java formatting. Never compress line breaks or statements to meet a line-count target.

- Write class and method Javadoc as expanded blocks. Start with a clear responsibility or contract; use `<p>` for additional paragraphs and document thread ownership, bounds, completion, and failure semantics where relevant. Use `{@link}`/`{@code}` for references and avoid invented author tags or comments that merely restate the method name.
- Create Disruptor mailboxes through `io.hyperraft.tools.concurrent.mailbox.BatchMailboxFactory`. Keep Disruptor imports inside its Tools adapter. Mailboxes are bounded and caller-driven; owners supply shared managed workers, stop admission, then drain or explicitly reject accepted work.

## Performance Report Format

All future performance reports must follow
[Performance Report Contract](docs/engineering/Performance-Report-Contract.md):
overview of E2E and core resource-position timings first, then all twelve normal-write
positions with JRaft gaps, evidence-qualified causes, candidate solutions and tried/
ruled-out experiment records. Preserve bilingual artifacts, old reports and explicit
UNKNOWN/N/A/NOT RUN states; never add overlapping spans or percentiles.

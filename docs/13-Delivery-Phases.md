# HyperRaft Delivery Phases

This document is the Source of Truth for implementation order,
validation timing, integration tests, benchmarks and release gates.

It does not redefine architecture.

## Global Rule

Production design and production code are completed before unit-test or
integration-test implementation begins.

Before the validation phase:

-   test cases and acceptance matrices may be designed in documents;
-   production code may be compiled and architecture/static checks may
    be run as required for implementation hygiene;
-   no unit-test code is added;
-   no integration-test code is added;
-   no benchmark result is claimed as acceptance evidence.

Validation code begins only after the production baseline for the
corresponding foundational capabilities is complete.

A phase marked "code complete" is not "correctness accepted".

## Phase 0 --- Design Freeze

Review and freeze:

-   PRD / TRD;
-   terminology;
-   Domain Model;
-   Package Architecture;
-   Class Design;
-   Data Structures;
-   Thread Model;
-   Protocol;
-   Correctness invariants;
-   Performance rules;
-   Observability contract;
-   delivery/validation gates.

Exit:

-   no unresolved ownership conflict;
-   no duplicate concept names;
-   every foundational capability has a documented owner and validation
    target.

## Phase 1 --- Core Protocol Production Code

Implement production code for:

-   Group / Replica state;
-   Election / PreVote / Vote;
-   Heartbeat;
-   Log Replication;
-   Commit;
-   ReadIndex baseline;
-   Membership / Configuration / Learner / Joint Consensus;
-   logical Log / LogEntry behavior.

No unit or integration test code is written in this phase.

Exit:

-   production code compiles;
-   architecture/static rules pass;
-   protocol behavior matches frozen design;
-   no test acceptance is claimed.

## Phase 2 --- Storage / Codec / Transport Production Code

Implement production code for:

-   persisted Log / Segment;
-   index lookup;
-   checksum/versioned format;
-   append/read/truncate/recovery primitives;
-   Snapshot persistence format;
-   Codec;
-   peer Transport;
-   compression SPI and initial LZ4 codec;
-   backpressure;
-   NodeDiscovery static implementation and SPI boundary.

No unit or integration test code is written in this phase.

## Phase 3 --- Runtime / Managed State Production Code

Implement production code for:

-   ReplicaAgent;
-   StateAgent;
-   StorageAgent;
-   SnapshotAgent;
-   AsyncSinkAgent;
-   ArchiveAgent when archive is enabled;
-   bounded handoff queues;
-   ManagedState;
-   StateMachine execution;
-   Snapshot capture/restore path;
-   startup Recovery execution;
-   compression ownership according to thread-model;
-   shutdown/drain ordering;
-   Multi-Group Agent assignment.

No unit or integration test code is written in this phase.

## Phase 4 --- API / Operational Completeness

Complete production-facing foundational capabilities:

-   submit/query API path;
-   Response/error model;
-   idempotency;
-   read path;
-   membership change API/runtime path;
-   Node discovery bootstrap;
-   Snapshot install/recovery;
-   configuration/lifecycle management required by the base SDK;
-   basic diagnostics hooks.

Observability registration points are added here or earlier where
required by the owning production path.

No unit or integration test code is written before the production
baseline is declared complete.

## Phase 5 --- Observability / Diagnostics

Implement:

-   internal metric registry;
-   counters/gauges/histogram recorders;
-   Prometheus exporter;
-   metric endpoint/integration;
-   diagnostic inspect/replay commands required for validation;
-   initial Grafana dashboard definitions or documented dashboard
    queries.

This phase is lower priority than protocol correctness and runtime
completeness, but must finish before production readiness review.

## Phase 6 --- Correctness Validation

Only now implement and run unit/property/simulator validation.

Scope:

-   protocol state-transition cases;
-   Raft safety invariants;
-   Log matching/truncation;
-   membership / Joint Consensus;
-   ReadIndex / Lease behavior;
-   Snapshot/recovery invariants;
-   storage format/recovery cases;
-   queue ownership/backpressure cases;
-   deterministic fault simulation.

Failures are fixed in production code, not weakened in tests.

## Phase 7 --- Real Integration Tests

Add a dedicated integration-test module using real core components.

Recommended module:

``` text
hyperraft-integration-tests
```

Use real:

-   three-node cluster;
-   Transport;
-   Storage;
-   Runtime Agents;
-   ManagedState;
-   Snapshot / Recovery.

Provide a small test fixture such as:

``` text
start
awaitLeader
submit
query
stopNode
restartNode
awaitConvergence
assertState
```

Minimum scenarios:

-   bootstrap and leader election;
-   write → replicate → commit → apply;
-   follower restart and catch-up;
-   leader crash and re-election;
-   WAL/Log recovery;
-   Snapshot recovery;
-   Snapshot + Log suffix recovery;
-   membership add/remove/learner promotion;
-   ReadIndex;
-   Lease read if enabled;
-   idempotent retry;
-   NodeDiscovery static resolution;
-   backpressure;
-   storage failure;
-   snapshot install.

Integration tests validate HyperRaft infrastructure, not a complex
trading business model.

## Phase 8 --- Benchmarks

Add:

``` text
hyperraft-benchmarks
```

Measure separately:

-   Log append;
-   fsync;
-   Codec;
-   Transport;
-   StateMachine apply/query;
-   proposal-to-commit;
-   end-to-end write;
-   ReadIndex/Lease read;
-   Snapshot capture/persist;
-   Recovery/replay;
-   Multi-Group capacity.

Record:

-   throughput;
-   P50/P95/P99/P99.9/Max;
-   CPU;
-   memory;
-   GC;
-   allocation/op;
-   queue depth/backpressure.

Use fixed hardware/JDK/message size/durability settings for regression
comparison.

A benchmark smoke run proves only that the benchmark executes; it is not
a performance acceptance result.

## Phase 9 --- Long-Running / Fault Validation

Run:

-   long-duration stability;
-   repeated leader changes;
-   restart loops;
-   disk pressure;
-   network partition/loss/reorder where supported;
-   Snapshot/recovery cycles;
-   Multi-Group load;
-   allocation stability;
-   metric/export stability.

Jepsen or an equivalent external distributed-systems validation
repository may be added separately.

## Validation Modules

Keep validation concerns separate:

``` text
hyperraft-simulator
    protocol/fault model

hyperraft-integration-tests
    real component composition

hyperraft-benchmarks
    performance regression

optional external repository
    Jepsen / long-running distributed validation
```

Do not create one generic testing framework that becomes another
platform inside HyperRaft.

## CI After Validation Modules Exist

### PR

-   compile/build;
-   architecture/static checks;
-   unit/correctness fast set;
-   integration smoke;
-   benchmark smoke.

### Nightly

-   full correctness suite;
-   simulator/fault seeds;
-   full integration suite;
-   performance baseline comparison;
-   recovery/fault scenarios.

### Release

Requires all production capability gates, correctness gates, real
integration scenarios, recovery verification and agreed long-running
tests.

## Future Phase --- Schema / DSL

After the base SDK is stable, separately evaluate:

-   declarative State Schema;
-   Command / Query DSL;
-   generated ManagedState;
-   generated Codec;
-   managed indexes;
-   online schema evolution.

The future DSL must reuse the existing ManagedState / Snapshot /
Recovery architecture rather than creating a second runtime.

## Sink Validation Addendum

Integration validation must include:

- committed Event → RealTimeSinkAgent → independent destination Cluster Command;
- source Leader crash after downstream ACK but before local volatile bookkeeping;
- Sink Cursor recovery/replay without duplicate authoritative source mutation;
- downstream unavailable while source Raft continues commit/apply within configured bounded buffering/replay policy;
- proof that destination Matching Cluster is not counted in source quorum;
- Follower receives Log before commit, learns `leaderCommit`, then applies in order.


## Additional mandatory v1 gate — ReadIndex Batching

Implement and validate per-Group bounded ReadIndex Batching alongside the baseline linearizable read before declaring the corresponding Raft read phase complete. Required: current-term commit prerequisite, fresh quorum context, joint-quorum correctness, StateAgent async apply barrier, term/role/deadline invalidation, explicit BUSY rejection, metrics, and comparable JRaft benchmark. `flows/03-Read-Flow.md` and `08-thread-model/10-ReadIndex-Batching.md` own the technical design.

## Historical regression gates to include in Phase 6/7 plans

Design these cases now; implement them only in the designated validation phases:

- follower durable ACK ordering versus fsync completion;
- higher-term fencing while durability/replication completions are in flight;
- stale generation/epoch buffer and queue completions;
- fixed-record ring publication under wrap-around;
- ReadIndex stale-context rejection and Joint Consensus read quorum;
- Snapshot capture while Apply advances and stale Snapshot handle release;
- crash between Snapshot artifact durability and recovery-anchor update;
- corrupted middle Segment / CRC mismatch enters quarantine rather than silent truncation;
- Snapshot + committed suffix replay produces exact State and progress;
- Sink notification overflow followed by Cursor rescan; multiple Events at one index preserve ordinal completion;
- archive/GC cannot remove the last recovery or Event replay source;
- deterministic fault simulation uses a recorded seed and reports the exact failing transition.

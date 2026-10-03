# Raft semantic matrix

The oracle is the Raft paper's safety rules and observable client/state-machine behavior. JRaft scenarios sharpen fault selection; JRaft implementation classes are not an oracle. IDs and current test mappings are in the [inventory](reference-test-inventory.md).

| Invariant / boundary | IDs | Observable acceptance assertion | Mode and present evidence |
|---|---|---|---|
| Election safety and quorum | ELECT-001–003, 007–011 | For each Group and term, at most one voter is leader. A lone voter in a three-voter Group cannot lead; a majority eventually can. Vote survives restart and stale replies cannot manufacture quorum. | Real Aeron: new `RaftSemanticAcceptanceTest` lone-voter case and existing `RaftElectionIntegrationTest`. Restart vote is only partially covered by existing transport test. |
| Leadership change | ELECT-004–006, 012; HEART-001–003 | A valid leader remains stable under heartbeats; after leader failure a surviving majority elects a higher-term leader. Minority cannot commit. | Real Aeron: new failover case and existing election suite. A true network partition still needs a deterministic adapter. |
| Log matching and leader completeness | LOG-002–009 | Equal `(index, term)` means equal prefix; committed commands remain after failover; old uncommitted tail never reaches business state. | New business Counter failover case checks committed history on the successor; existing replication/apply suites cover catch-up and repair. Duplicate/reordered delivery needs a deterministic fault adapter. |
| Commit boundary | COMMIT-001–006 | Local append does not imply commitment. No quorum cannot return a committed write result. `commitIndex` never decreases. An older-term entry cannot be committed solely by counting its own replicas. | Real Aeron: new no-quorum write case and existing replication suite. Focused replication units exercise the current-term rule and follower commit cap; a controlled acceptance scenario for the current-term rule remains open. |
| Apply boundary | APPLY-001–007 | Only committed entries are applied, in index order, without gaps or repeat within a runtime lifecycle; failure stops at its position; Groups remain isolated. | Existing `ApplyPipelineIntegrationTest`; new business Counter checks the ordered command sequence at every replica. |
| Client contract | WRITE-001–006 | Success implies commit plus leader apply. A sent but unanswered side-effect write has unknown outcome; retry is safe only when unsent or explicitly rejected. Capacity exhaustion is visible. | Existing typed-write suite and new business Counter case. |
| Linearizable read | READ-001–010 | A read after completed write observes it. No quorum cannot return linearizable data. Read waits for apply barrier and cannot silently degrade to local. | Real Aeron: new write/read case and existing query suite. Batching and stale-ACK fault cases need dedicated acceptance. |
| Multi-Group | LOG-010; APPLY-007; MULTI-001–005 | A Group's term, log, apply and business state do not contaminate another; one Group's failure does not stop another. | Existing multi-Group, apply, and typed-write integration suites. The 1/10/100 thread ownership gate remains unverified. |

## Assertion rules

- Observe client responses, state-machine history, and read-only node/group views. Do not invoke `ReplicaRuntime` or private flow methods from acceptance tests.
- A timeout is evidence only for bounded non-success, never proof that a command was not appended. Check the business state and commit boundary separately.
- A write acknowledged after leader apply may precede follower apply; convergence is an eventual assertion with a bounded deadline.
- `exactly once` refers to a log position during a normal runtime lifecycle. It makes no durable deduplication promise for an unknown client retry.
- Existing tests that construct `PeerMessage` directly remain internal protocol tests until rewritten through a fault adapter. Their scenario can still inform acceptance requirements.

## Current gaps

The [inventory](reference-test-inventory.md) marks missing executable gates explicitly. In particular: deterministic delay/drop/duplicate/reorder/partition, a controlled prior-term commitment acceptance scenario, read quorum ACK faults, and several architecture resource gates are not proven by the new real-Aeron cases. An operation-history linearizability checker for concurrent writes/reads has not been introduced; final counter equality is weaker evidence and must not be described as a linearizability proof. Do not mark these PASS from nearby tests.

# Existing test audit

Audit date: 2026-10-03; repository working tree contained ongoing, uncommitted architecture changes. Classification is by source file and test intent, not a claim that every method has been reworked. Nothing was deleted because existing behavior gates must remain while replacement acceptance coverage is incomplete.

`KEEP` means useful current behavior evidence; `REWRITE` means preserve the scenario but move orchestration and assertions behind the behavior harness; `INTERNAL_UNIT` means a focused algorithm/codec/storage unit test may remain implementation-aware; `ACCEPTANCE` means business or external behavior can be expressed without a private algorithm. A file can have both KEEP and REWRITE methods.

| Existing file or group | Classification | Reason / migration |
|---|---|---|
| `hyperraft-integration-test/.../RaftElectionIntegrationTest.java` | KEEP + REWRITE | Majority election, leader failover and stable heartbeat are external scenarios. Direct `PeerMessage` and election-round inspection are internal protocol checks; move to deterministic fault adapter later. |
| `.../ElectionSafetyIntegrationTest.java` | REWRITE | Duplicate/stale/nonmember vote safety is valuable, but direct message construction ties the acceptance shape to current wire/handler structure. |
| `.../LogReplicationIntegrationTest.java` | KEEP + REWRITE | Commit, catch-up, repair and failover are protocol scenarios. Tests use `replica().entry()` and progress internals; add business ledger outcomes before retiring these diagnostics. |
| `.../ApplyPipelineIntegrationTest.java` | KEEP + REWRITE | Ordered apply, no uncommitted apply and failure isolation are required. Direct low-level append/heartbeat injection remains internal evidence. |
| `.../TypedWriteIntegrationTest.java` | KEEP + REWRITE | Real client/Aeron semantics are strong; large mixed suite should be split by write, failure, overload and codec behavior. Preserve all cases until replacements pass. |
| `.../QueryIntegrationTest.java` | KEEP + REWRITE | Client read behavior is acceptance-worthy. Assertions on query process stages and NO_OP internals should move to focused internal tests. |
| `.../MultiGroupIntegrationTest.java` | KEEP + REWRITE | Group isolation is external; direct term injection and replica internals are implementation-oriented. |
| `.../PeerTransportIntegrationTest.java` | KEEP + REWRITE | Real Aeron, bounded queue and shutdown are discipline gates. Direct protocol messages should be separated from the external transport contract. |
| `.../ClusterHarness.java` | KEEP | Existing real-Aeron resource assembly is reused by the new facade. It remains lower-level test plumbing while the acceptance vocabulary stabilizes. |
| `hyperraft-replication/.../ReplicationSafetyTest.java` | INTERNAL_UNIT | Focused replication-rule checks. |
| `hyperraft-runtime/.../ReadIndexCoordinatorTest.java`, `ReplicaElectionTest.java`, `ReplicaElectionPersistenceTest.java`, `ApplyGroupTest.java`, `StateStripeTest.java` | INTERNAL_UNIT | Focused state/round/scheduling checks, not acceptance oracles. |
| `hyperraft-client/.../ClientRequestsTest.java`, `WriteExchangeTest.java`; `hyperraft-server/.../QueryExecutionTest.java` | INTERNAL_UNIT | Focused client/server request lifecycle units. |
| `hyperraft-storage/.../FileLogStorageTest.java`; `hyperraft-transport/.../DefaultQueryCodecTest.java`, `QueryRpcCodecTest.java` | INTERNAL_UNIT | Storage and wire contract units. |
| `hyperraft-spring-boot-starter/.../HyperRaftStarterSmokeTest.java` | KEEP | Public integration/assembly smoke test. |
| `hyperraft-benchmark/.../BenchmarkFrameworkTest.java` | OUT OF SCOPE | Benchmark module is excluded from normal builds and untouched in this task. |

No `DELETE` candidate is safe to remove yet: many internal-facing integration tests currently provide the only executable evidence for specific fault boundaries. New `RaftSemanticAcceptanceTest` and `AeronDisciplineAcceptanceTest` are `ACCEPTANCE`; `ArchitectureBoundaryTest` and the deliberately failing `ReplicaInboxBackpressureTest` are architecture gates; `CounterStateMachine` and `RaftClusterHarness` are test-only collaborators.

# Fault × capability matrix

The [inventory](reference-test-inventory.md) owns exact method mappings and the
[generated report](gate-results.md) records their executed results. These
bounded scenarios do not constitute an exhaustive failure campaign.

| Fault | Capability / IDs | Required invariant | Current executable coverage |
| --- | --- | --- | --- |
| Stop Leader, majority survives | ELECT-005; LOG-008; WRITE-006 | Higher-term Leader, retained committed history, resumed writes | Real-Aeron election, semantic and typed-write tests |
| Stop followers until only minority remains | ELECT-002; COMMIT-006; READ-002 | No committed write or linearizable-read success | Real-Aeron no-quorum write/query tests |
| Old Leader rejoins | ELECT-006; LOG-008; RECOVERY-005 | Current term wins; recovered committed business state converges | RaftElectionIntegrationTest and RecoveryAcceptanceTest |
| Minority/majority partition | ELECT-012; LOG-007 | Minority cannot commit; majority leads; heal converges | FaultRaftAcceptanceTest#minorityLeaderCannotCommitAndMajorityConvergesAfterHeal |
| Stale/duplicate election replies | ELECT-009–010 | Replies cannot manufacture a quorum | ElectionSafetyIntegrationTest plus persisted split-vote recovery |
| Duplicate replication | LOG-005; APPLY-004 | One log position and business apply | FaultRaftAcceptanceTest#duplicateReplicationAndAckApplyBusinessCommandOnce |
| Delayed old-term replication | LOG-006; LOG-002 | Cannot overwrite the new Leader's valid history | FaultRaftAcceptanceTest#delayedOldTermReplicationCannotOverwriteNewLeaderHistory |
| Offline follower / Snapshot transfer delay | LOG-004; SNAPSHOT-004–005 | Catch-up and convergence through log or Snapshot | LogReplicationIntegrationTest, RecoveryAcceptanceTest and SnapshotFaultAcceptanceTest |
| Slow StateMachine | APPLY-006; READ-004; BOUND-005 | Ordered apply, read barrier and bounded scheduling | Apply/query and typed-write integration tests |
| Outbound/inbound pressure | AERON-002, 006–007; BOUND-001–006 | Accepted critical work retries or explicitly fails | AeronOfferDisciplineTest, ReplicaInboxBackpressureTest and fragmented peer retry acceptance |
| Persistence crash boundary / corruption | RECOVERY-008; ELECT-007 | Valid recovery or explicit refusal to start | ReplicaRecoveryTest and RecoveryAcceptanceTest; not physical power-loss testing |
| Snapshot corruption / partial transfer | SNAPSHOT-006 | No partially restored/corrupt state is served | SnapshotAcceptanceTest, FileSnapshotStorageTest and SnapshotFaultAcceptanceTest |
| Lost Client response after send | WRITE-003 | UNKNOWN_OUTCOME with no automatic side-effect resend | TypedWriteIntegrationTest through LostResponseClient |

FaultNetwork already wraps real Aeron delivery with bounded queues. A future
seeded randomized suite can combine these operations and compare full
committed histories, recording seeds and terminal views. Such a campaign and
physical-host crash testing are not claimed by the current finite cases.
Benchmark remains NOT RUN.

## Bounded shared-owner isolation — 2026-10-27

These are correctness tests with fixed work and controlled latches/faults, not
capacity or latency-SLA measurements.

| Scenario | Executable coverage | Assertion and boundary |
|---|---|---|
| 80% hot backlog, 10/100/500 Groups | `MultiGroupIsolationTest#eightyPercentHotBacklogYieldsToColdGroupsThroughFiveHundredGroups` | Cold work starts after at most eight hot entries; all ordered committed entries apply |
| Blocked business callback | `MultiGroupIsolationTest#blockedCallbackDelaysItsStripeButOtherStripeProgressesThenRecovers` | Other Stripe advances; same Stripe waits until the callback is released, then recovers |
| One delayed and one failed storage operation | `MultiGroupStorageIsolationTest#slowAndFailedGroupsDoNotStrandColdDurableWorkWhenAWorkerRemains` | With one shared worker still available, cold writes commit and survive reopen; failed work cannot report success |
| Group-scoped partition, stale traffic, conflict repair and restart | `FaultRaftAcceptanceTest#delayedOldTermAndRestartDoNotCrossGroupDurableHistories` | Group B commits while A is partitioned; A's uncommitted suffix never enters the applied ledger; both histories recover after restart |

Storage failure above is injected at the Runtime I/O operation boundary. It does
not claim a physical disk failure or a sustained mixed-fault performance test.
Outer fixture budgets include real durable-log creation; post-admission progress
assertions retain separate five-second bounds. No callback is forcibly preempted.

# Rebalance Executor MVP gate review

The tests below cover the Rebalance phase's new behavioral obligations. Their
results must be read together with the generated [Current Gate results](gate-results.md)
and a final `clean build --offline --no-daemon`. A passing test establishes
the stated scenario, not a general proof of Raft correctness.

Verified on 2026-10-03 with `./gradlew clean build --offline --no-daemon`:
65 JUnit suites, 334 tests, 0 failures, 0 errors, and 0 skipped. The existing
Current Gate inventory renders 123 PASS, 0 FAIL, 0 missing, and 0
misclassified from those XML reports. Benchmark: NOT RUN.

| Scenario | Executable evidence |
|---|---|
| Learner migration and add before remove | `RebalanceExecutorTest#learnerMigrationConvergesAfterCatchUpWithoutPrematureRemoval` |
| Voter migration through Joint Consensus | `RebalanceAeronAcceptanceTest#newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` |
| Role swap keeps former Voter as Learner | `RebalanceExecutorTest#roleSwapUsesJointReplacementAndKeepsFormerVoterAsLearner` |
| New target Replica and Snapshot catch-up | `RebalanceAeronAcceptanceTest#newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` |
| Remove current Leader only after transfer | `RebalanceAeronAcceptanceTest#newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` |
| Completely new Voter set, one replacement at a time | `RebalanceExecutorTest#completelyNewVoterSetReplacesOneAtATimeAndTransfersLeaderLast` |
| Executor restart during catch-up | `RebalanceExecutorTest#executorRestartDuringCatchUpReobservesMembershipAndResumes` |
| Lost replacement response, retry, idempotence | `RebalanceExecutorTest#responseLossAfterVoterReplacementReobservesActualMembership` |
| Leader change during catch-up | `RebalanceExecutorTest#leaderChangeDuringCatchUpUsesNewActualLeader` |
| Peer partition during catch-up and heal | `RebalanceAeronAcceptanceTest#peerPartitionDuringCatchUpKeepsSourceVoterUntilHeal` |
| Target and source unavailable, then restart | `RebalanceAeronAcceptanceTest#unavailableTargetBlocksWithoutRemovingVoterThenResumesAfterRestart`; `#unavailableSourceBlocksCleanupThenResumesAfterRestart` |
| Duplicate and conflicting same Group requests | `RebalanceExecutorTest#sameTargetAttachesWhileDifferentTargetAndSharedNodePressureReject` |
| Membership conflict | `RebalanceExecutorTest#concurrentMembershipChangeWaitsThenReconcilesFreshState` |
| Multi-Group resource bound | `RebalanceExecutorTest#manyGroupsCannotExceedSharedWorkerAndAdmissionBounds` |
| Multi-Group hosting isolation | `RebalanceAeronAcceptanceTest#newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` |
| Final stable Membership and hosted set | `RebalanceAeronAcceptanceTest#newVoterMigratesThroughSnapshotLearnerJointAndSafeCleanup` |
| Runtime Replica lifecycle and restart tombstone | `DynamicReplicaLifecycleAcceptanceTest#absentTargetStartsAsLearnerInstallsSnapshotAndRecoversOnRestart` |
| Wire codec, absent fields, truncated frame | `AdminRpcCodecTest` |

No benchmark is part of this gate. The Admin RPC assumes a trusted internal
deployment; `CommittedRemoval` is a quorum ReadIndex based operational guard,
not a signed proof. Static Registry inventory must be complete and reachable
for final convergence verification.

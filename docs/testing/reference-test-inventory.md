# Reference test inventory

Each row is an obligation. A named test is an implementation candidate, **not a PASS claim**. `MISSING` means an active or architecture gate still lacks an identified executable test. Source keys resolve in [reference-sources.md](reference-sources.md). Future scenarios are specified in [future-capability-gates.md](future-capability-gates.md).

| Source | Source test / scenario | Semantic requirement | HyperRaft test | Capability | Status |
|---|---|---|---|---|---|
| R | HR-ELECT-001 — Figure 2 Election Safety / §5.2 | At most one leader per term | RaftSemanticAcceptanceTest#leaderFailure_withSurvivingMajorityElectsHigherTermLeader | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-002 — NodeTest.testNoLeader | No voter minority elects a leader | RaftSemanticAcceptanceTest#loneReachableVoter_cannotElectLeader | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-003 — NodeTest.testTripleNodes | A voter majority eventually elects a leader | RaftElectionIntegrationTest#fiveVotersKeepQuorumWithThreeAndCannotElectWithTwo | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-004 — NodeTest.testLeaderShouldNotChange | Heartbeats keep a valid leader stable | RaftElectionIntegrationTest#threeNodesElectOneLeaderAndHeartbeatsKeepItStable | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-005 — NodeTest.testLeaderFail | Surviving majority elects a higher-term leader | RaftSemanticAcceptanceTest#leaderFailure_withSurvivingMajorityElectsHigherTermLeader | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-006 — NodeTest.testLeaderFail | Old leader rejoins under the current term | RaftElectionIntegrationTest#stoppedLeaderIsReplacedAndOldLeaderRejoinsAsFollower | ELECT | ACTIVE_GATE |
| R | HR-ELECT-007 — Figure 2 Election Safety / §5.2 | Vote remains exclusive across restart | PeerTransportIntegrationTest#persistedVotePreventsSecondGrantInSameTerm | ELECT | ACTIVE_GATE |
| R | HR-ELECT-008 — Figure 2 Election Safety / §5.2 | Higher term makes leader step down | RaftElectionIntegrationTest#higherTermResponseMakesLeaderStepDown | ELECT | ACTIVE_GATE |
| R | HR-ELECT-009 — Figure 2 Election Safety / §5.2 | Stale election response cannot count | ElectionSafetyIntegrationTest#duplicateStaleAndNonMemberMessagesCannotCreateQuorum | ELECT | ACTIVE_GATE |
| R | HR-ELECT-010 — Figure 2 Election Safety / §5.2 | Split vote eventually recovers | RaftElectionIntegrationTest#persistedTwoToTwoSplitVoteRecoversInANewTerm | ELECT | ACTIVE_GATE |
| J1 | HR-ELECT-011 — NodeTest.testPreVote | Pre-vote does not persist term or vote | RaftElectionIntegrationTest#loneVoterCannotElectLeader | ELECT | ACTIVE_GATE |
| R; A3 | HR-ELECT-012 — §5.4 quorum / ClusterNetworkPartitionTest.shouldStartClusterThenElectNewLeaderAfterPartition | Minority leader cannot commit; majority can lead | MISSING fault adapter | ELECT | ACTIVE_GATE |
| R | HR-HEART-001 — Figure 2 AppendEntries heartbeat / §5.2 | Valid heartbeat resets election timeout | RaftElectionIntegrationTest#threeNodesElectOneLeaderAndHeartbeatsKeepItStable | HEART | ACTIVE_GATE |
| R | HR-HEART-002 — Figure 2 AppendEntries heartbeat / §5.2 | Stale heartbeat cannot seize leadership or suppress election | RaftElectionIntegrationTest#staleHeartbeatDoesNotRefreshElectionDeadline | HEART | ACTIVE_GATE |
| R | HR-HEART-003 — Figure 2 AppendEntries heartbeat / §5.2 | Missing heartbeats trigger election | RaftSemanticAcceptanceTest#leaderFailure_withSurvivingMajorityElectsHigherTermLeader | HEART | ACTIVE_GATE |
| R | HR-HEART-004 — Figure 2 AppendEntries heartbeat / §5.2 | Heartbeats do not append business entries | QueryIntegrationTest#realAeronReadPathsAndLeaderNoOp | HEART | ACTIVE_GATE |
| J1 | HR-LOG-001 — NodeTest.testTripleNodes | Leader entry reaches a majority | LogReplicationIntegrationTest#singleEntryReplicatesAndCommitReachesFollowers | LOG | ACTIVE_GATE |
| R | HR-LOG-002 — Figure 2 Log Matching / §§5.3–5.4 | Same index and term imply matching prefix | LogReplicationIntegrationTest#conflictingSuffixRejectsBacktracksAndRepairs | LOG | ACTIVE_GATE |
| R | HR-LOG-003 — Figure 2 Log Matching / §§5.3–5.4 | Conflicting follower suffix is repaired | LogReplicationIntegrationTest#conflictingSuffixRejectsBacktracksAndRepairs | LOG | ACTIVE_GATE |
| J1 | HR-LOG-004 — NodeTest.testRecoverFollower | Lagging follower catches up | LogReplicationIntegrationTest#disconnectedFollowerCatchesUpFromMissingEntries | LOG | ACTIVE_GATE |
| R | HR-LOG-005 — Figure 2 Log Matching / §§5.3–5.4 | Duplicate replication does not duplicate log | MISSING fault adapter | LOG | ACTIVE_GATE |
| R | HR-LOG-006 — Figure 2 Log Matching / §§5.3–5.4 | Stale replication does not overwrite newer log | MISSING fault adapter | LOG | ACTIVE_GATE |
| R; A3 | HR-LOG-007 — §5.4 / ClusterNetworkPartitionTest.shouldNotAllowLogReplayBeyondCommitPosition | Uncommitted old-leader suffix may be overwritten but never applied | LogReplicationIntegrationTest#isolatedUncommittedEntryIsOverwrittenAfterFailover | LOG | ACTIVE_GATE |
| J1 | HR-LOG-008 — NodeTest.testLeaderFail | Committed entry survives leader failover | RaftSemanticAcceptanceTest#leaderFailure_preservesCommittedBusinessHistoryAndContinuesWrites | LOG | ACTIVE_GATE |
| R; J1 | HR-LOG-009 — §5.4 Leader Completeness / NodeTest.testLeaderFail | New leader contains committed entries | RaftSemanticAcceptanceTest#leaderFailure_preservesCommittedBusinessHistoryAndContinuesWrites | LOG | ACTIVE_GATE |
| R | HR-LOG-010 — Figure 2 Log Matching / §§5.3–5.4 | Group logs remain isolated | LogReplicationIntegrationTest#twoGroupsKeepLogsCommitsAndProgressSeparate | LOG | ACTIVE_GATE |
| R | HR-COMMIT-001 — Figure 2 leader commit rule / §5.4 | Durable local append alone is not commit | LogReplicationIntegrationTest#loneLeaderAppendsLocallyWithoutCommit | COMMIT | ACTIVE_GATE |
| R | HR-COMMIT-002 — Figure 2 leader commit rule / §5.4 | Quorum replication is required for commit | LogReplicationIntegrationTest#loneLeaderAppendsLocallyWithoutCommit; #singleEntryReplicatesAndCommitReachesFollowers | COMMIT | ACTIVE_GATE |
| R | HR-COMMIT-003 — Figure 2 leader commit rule / §5.4 | Commit index is monotonic | RaftSemanticAcceptanceTest#committedWrites_areOrderedAndVisibleToLinearizableRead | COMMIT | ACTIVE_GATE |
| R | HR-COMMIT-004 — Figure 2 leader commit rule / §5.4 | Prior-term entry follows current-term commit rule | ReplicationSafetyTest#majorityOfOldTermEntryCannotCommitUntilCurrentTermEntryDoes (internal unit) | COMMIT | ACTIVE_GATE |
| R | HR-COMMIT-005 — Figure 2 leader commit rule / §5.4 | Follower commit is bounded by leaderCommit and local end | ReplicationSafetyTest#followerWithShortLog_capsLeaderCommitAtLocalEndWithoutRegression (internal unit) | COMMIT | ACTIVE_GATE |
| J1 | HR-COMMIT-006 — NodeTest.testNoLeader | No quorum write cannot report committed success | RaftSemanticAcceptanceTest#isolatedVoter_writeCannotReturnCommittedSuccess | COMMIT | ACTIVE_GATE |
| R | HR-APPLY-001 — Figure 2 apply committed entries in index order | Only committed entries reach business apply | ApplyPipelineIntegrationTest#leaderAppliesOnlyAfterCommit | APPLY | ACTIVE_GATE |
| R | HR-APPLY-002 — Figure 2 apply committed entries in index order | Apply follows log index order | ApplyPipelineIntegrationTest#everyReplicaAppliesEntriesInStrictIndexOrder | APPLY | ACTIVE_GATE |
| R | HR-APPLY-003 — Figure 2 apply committed entries in index order | No committed position is skipped | ApplyPipelineIntegrationTest#commitJumpDrainsAllUnappliedIndices | APPLY | ACTIVE_GATE |
| R | HR-APPLY-004 — Figure 2 apply committed entries in index order | A position is applied once during one runtime lifecycle | ApplyPipelineIntegrationTest#repeatedHeartbeatsDoNotReapplyCommittedEntries | APPLY | ACTIVE_GATE |
| J1 | HR-APPLY-005 — NodeTest.testTripleNodes | Healthy replicas apply the same committed sequence | RaftSemanticAcceptanceTest#committedWrites_areOrderedAndVisibleToLinearizableRead | APPLY | ACTIVE_GATE |
| R | HR-APPLY-006 — Figure 2 apply committed entries in index order | Apply failure stops at failing position | ApplyPipelineIntegrationTest#applyFailureStopsAtFailedIndexWhileRaftContinues | APPLY | ACTIVE_GATE |
| R | HR-APPLY-007 — Figure 2 apply committed entries in index order | One Group apply failure does not halt another | ApplyPipelineIntegrationTest#oneGroupApplyFailureDoesNotStopAnotherGroup | APPLY | ACTIVE_GATE |
| J1 | HR-WRITE-001 — NodeTest.testTripleNodes commit-before-apply callback | Successful response requires commit and leader apply | TypedWriteIntegrationTest#responseWaitsForLeaderStateMachineApply | WRITE | ACTIVE_GATE |
| J1 | HR-WRITE-002 — NodeTest.testNoLeader | Follower rejects write without appending | TypedWriteIntegrationTest#followerReturnsLeaderHintAndClientRetriesOnlyOnce | WRITE | ACTIVE_GATE |
| HyperRaft client contract | HR-WRITE-003 — sent request with lost response | Ambiguous sent request returns UNKNOWN_OUTCOME without automatic retry | TypedWriteIntegrationTest#lostSuccessResponseIsUnknownAndDoesNotResend | WRITE | ACTIVE_GATE |
| HyperRaft client contract | HR-WRITE-004 — failure before send | Unsent request may retry safely | TypedWriteIntegrationTest#unsentRequestRetriesAnotherBootstrapEndpoint | WRITE | ACTIVE_GATE |
| J1 | HR-WRITE-005 — NodeTest.testNodeTaskOverload | Inflight limit returns explicit backpressure | TypedWriteIntegrationTest#clientInflightLimitReturnsBackpressure | WRITE | ACTIVE_GATE |
| J1 | HR-WRITE-006 — NodeTest.testLeaderFail | Client can write after leader failover | RaftSemanticAcceptanceTest#leaderFailure_preservesCommittedBusinessHistoryAndContinuesWrites | WRITE | ACTIVE_GATE |
| J2 | HR-READ-001 — NodeTest.testReadIndex | Linearizable read sees preceding successful write | RaftSemanticAcceptanceTest#committedWrites_areOrderedAndVisibleToLinearizableRead | READ | ACTIVE_GATE |
| J2 | HR-READ-002 — NodeTest.testReadIndexHeartbeatResponseClosureFailsWhenFilteredRecipientsCannotReachQuorum | No quorum prevents linearizable read success | QueryIntegrationTest#noQuorumNeverDowngradesLinearizableButLocalStillReads | READ | ACTIVE_GATE |
| J2 | HR-READ-003 — NodeTest.testReadIndex follower path | Follower cannot return stale state as linearizable | QueryIntegrationTest#realAeronReadPathsAndLeaderNoOp (follower bootstrap redirects default read to leader) | READ | ACTIVE_GATE |
| R | HR-READ-004 — §8 read-only linearizability precautions | Read barrier waits for applied index | QueryIntegrationTest#readWaitsForAppliedBarrierAndQueryDoesNotRaceApply | READ | ACTIVE_GATE |
| R | HR-READ-005 — §8 current-term no-op before read | New leader commits in current term before read service | QueryIntegrationTest#newLeaderCommitsItsNoOpBeforeServingRead | READ | ACTIVE_GATE |
| R | HR-READ-006 — §8 read-only linearizability precautions | Read batch shares one safe quorum round | ReadIndexCoordinatorTest#oneRoundCompletesHundredReadsAtCapturedBarrier (internal unit) | READ | ACTIVE_GATE |
| J2 | HR-READ-007 — NodeTest.testReadIndexHeartbeatResponseClosureFailsWhenFilteredRecipientsCannotReachQuorum | Stale or duplicate ACK cannot satisfy read quorum | ReadIndexCoordinatorTest#staleDuplicateAndWrongTermResponsesNeverFormQuorum (internal unit) | READ | ACTIVE_GATE |
| R | HR-READ-008 — §8 deposed leader must not serve read | Step-down invalidates pending reads | ReadIndexCoordinatorTest#termChangeAndDeadlineFailPendingReads (internal unit) | READ | ACTIVE_GATE |
| R | HR-READ-009 — §8 stale leader cannot answer linearizable read | No silent downgrade from linearizable to local | QueryIntegrationTest#noQuorumNeverDowngradesLinearizableButLocalStillReads | READ | ACTIVE_GATE |
| R | HR-READ-010 — §8 read-only linearizability precautions | Local read may return lagging applied state | MISSING | READ | ACTIVE_GATE |
| R | HR-RECOVERY-001 — Figure 2 persistent state and §7 replay | Restart restores currentTerm and votedFor | MultiGroupIntegrationTest#electionMetadataRecoversIndependentlyAfterRestart | RECOVERY | ACTIVE_GATE |
| R | HR-RECOVERY-002 — Figure 2 persistent state and §7 replay | Restart restores persistent log | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-003 — Figure 2 persistent state and §7 replay | Only committed log is replayed | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-004 — Figure 2 persistent state and §7 replay | Replay preserves index order | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-005 — Figure 2 persistent state and §7 replay | Restored business state matches committed pre-crash state | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-006 — Figure 2 persistent state and §7 replay | Uncommitted suffix never enters restored business state | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-007 — Figure 2 persistent state and §7 replay | Repeated restart has deterministic result | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-RECOVERY-008 — Figure 2 persistent state and §7 replay | Crash at persistence boundary yields valid state or explicit corruption error | SPEC ONLY | RECOVERY | FUTURE_GATE |
| J1 | HR-RECOVERY-009 — NodeTest.testLeaderFail restart/rejoin | Restarted follower catches up | SPEC ONLY | RECOVERY | FUTURE_GATE |
| R | HR-SNAPSHOT-001 — §7 snapshot boundary | Snapshot records lastIncludedIndex and lastIncludedTerm | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| R | HR-SNAPSHOT-002 — §7 snapshot boundary | Snapshot represents a complete applied state | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| J3 | HR-SNAPSHOT-003 — NodeTest.testRestoreSnasphot | Snapshot plus tail replay recovers committed state | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| J3 | HR-SNAPSHOT-004 — NodeTest.testInstallSnapshot | Lagging follower installs snapshot | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| J3 | HR-SNAPSHOT-005 — NodeTest.testInstallSnapshot | Incremental replication resumes after snapshot install | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| R | HR-SNAPSHOT-006 — §7 snapshot boundary | Corrupt snapshot is rejected | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| R | HR-SNAPSHOT-007 — §7 snapshot boundary | Compaction waits for completed snapshot | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| R | HR-SNAPSHOT-008 — §7 snapshot boundary | Snapshots stay Group-local | SPEC ONLY | SNAPSHOT | FUTURE_GATE |
| J3 | HR-MEMBER-001 — NodeTest.testTripleNodesWithLearners | Learner does not vote | SPEC ONLY | MEMBER | FUTURE_GATE |
| J3 | HR-MEMBER-002 — NodeTest.testTripleNodesWithLearners | Learner is excluded from voter quorum | SPEC ONLY | MEMBER | FUTURE_GATE |
| J3 | HR-MEMBER-003 — NodeTest.testTripleNodesWithLearners | Added learner catches up | SPEC ONLY | MEMBER | FUTURE_GATE |
| R | HR-MEMBER-004 — §6 joint consensus | Promotion uses valid membership transition | SPEC ONLY | MEMBER | FUTURE_GATE |
| J3 | HR-MEMBER-005 — NodeTest.testChangePeersStepsDownInJointConsensus | Joint consensus requires old and new quorums | SPEC ONLY | MEMBER | FUTURE_GATE |
| R | HR-MEMBER-006 — §6 joint consensus | Removed voter stops counting in quorum | SPEC ONLY | MEMBER | FUTURE_GATE |
| R | HR-MEMBER-007 — §6 joint consensus | Only one concurrent Group membership change | SPEC ONLY | MEMBER | FUTURE_GATE |
| R | HR-MEMBER-008 — §6 joint consensus | Leader removal or transfer preserves safety | SPEC ONLY | MEMBER | FUTURE_GATE |
| R | HR-MEMBER-009 — §6 joint consensus | Restart during joint consensus restores membership | SPEC ONLY | MEMBER | FUTURE_GATE |
| HyperRaft original goals | HR-MULTI-001 — independent Raft Groups | Groups have independent terms leaders logs commit apply and state | MultiGroupIntegrationTest#threeNodesElectOneLeaderPerGroup | MULTI | ACTIVE_GATE |
| HyperRaft original goals | HR-MULTI-002 — independent Raft Groups | Group failure does not stop other Group consensus | TypedWriteIntegrationTest#applyFailureInOneGroupDoesNotStopAnotherGroup | MULTI | ACTIVE_GATE |
| HyperRaft original goals | HR-MULTI-003 — independent Raft Groups | Group count does not create per-Group pools | MISSING | MULTI | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-MULTI-004 — independent Raft Groups | Shared resource saturation is explicit | MISSING | MULTI | ACTIVE_GATE |
| HyperRaft original goals | HR-MULTI-005 — independent Raft Groups | Leader distribution does not alter correctness | MISSING | MULTI | ACTIVE_GATE |
| A1; A4 | HR-AERON-001 — PublicationTest.testPositionUponSuccess / Publication.offer | Positive offer position means accepted | PeerTransportIntegrationTest#realAeronCarriesVoteAndCorrelatedVoteResult | AERON | ACTIVE_GATE |
| A1 | HR-AERON-002 — PublicationTest.returnsBackPressuredIfPublicationLimitReached | BACK_PRESSURED is not sent success | MISSING | AERON | ACTIVE_GATE |
| A1 | HR-AERON-003 — PublicationTest.returnsNotConnectedIfPublicationLimitReachedAndNotConnected | NOT_CONNECTED is not silent success | AeronDisciplineAcceptanceTest#noSubscriber_sendFailsExplicitlyAndReturnsOutboundCredit | AERON | ACTIVE_GATE |
| A1 | HR-AERON-004 — PublicationTest.returnsAdminActionIfTermWasRotated | ADMIN_ACTION cannot lose admitted critical message | MISSING | AERON | ACTIVE_GATE |
| A1 | HR-AERON-005 — PublicationTest.returnsClosedIfPublicationWasClosed / returnsMaxPositionExceededIfPublicationLimitReached | CLOSED and MAX_POSITION are explicit failures | MISSING | AERON | ACTIVE_GATE |
| A4 | HR-AERON-006 — Publication.offer / FragmentAssembler contract | Outbound queue is bounded | PeerTransportIntegrationTest#boundedAeronOutboundRejectsOverflowAndCloseFailsPending | AERON | ACTIVE_GATE |
| A4 | HR-AERON-007 — Publication.offer / FragmentAssembler contract | Accepted retry work completes or fails after pressure clears | MISSING | AERON | ACTIVE_GATE |
| A2 | HR-AERON-010 — FragmentedMessageTest.shouldReceivePublishedMessage | Fragments reassemble once | TypedWriteIntegrationTest#largeCommandPayloadIsPreservedAndOversizeRejectedBeforeSend | AERON | ACTIVE_GATE |
| A4 | HR-AERON-011 — Publication.offer / FragmentAssembler contract | Malformed frame cannot reach consensus | AeronDisciplineAcceptanceTest#malformedFrameIsRejectedAndSubsequentPublicationRetainsOrder | AERON | ACTIVE_GATE |
| A4 | HR-AERON-012 — Publication.offer / FragmentAssembler contract | Publication stream preserves order | AeronDisciplineAcceptanceTest#malformedFrameIsRejectedAndSubsequentPublicationRetainsOrder | AERON | ACTIVE_GATE |
| A2; A4 | HR-AERON-013 — FragmentedMessageTest.shouldReceivePublishedMessage / maxMessageLength | Large payload is not truncated | TypedWriteIntegrationTest#largeCommandPayloadIsPreservedAndOversizeRejectedBeforeSend | AERON | ACTIVE_GATE |
| A4 | HR-AERON-014 — Publication.offer / FragmentAssembler contract | Shutdown settles pending sends | PeerTransportIntegrationTest#boundedAeronOutboundRejectsOverflowAndCloseFailsPending | AERON | ACTIVE_GATE |
| HyperRaft original goals | HR-ARCH-001 — single-writer and module ownership | Protocol mutable state has one writer model | MISSING | ARCH | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-ARCH-002 — single-writer and module ownership | Aeron poll callback does not concurrently mutate multiple owners | MISSING | ARCH | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-ARCH-003 — single-writer and module ownership | StateMachine apply/query follow one owner contract | QueryIntegrationTest#readWaitsForAppliedBarrierAndQueryDoesNotRaceApply | ARCH | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-ARCH-004 — single-writer and module ownership | Threads do not scale linearly with Group count | MISSING | ARCH | ARCHITECTURE_GATE |
| HyperRaft module architecture | HR-ARCH-005 — 13-Package-Map dependency direction | Core/Consensus exclude infrastructure; Transport excludes Raft implementation imports | ArchitectureBoundaryTest#domainAndTransportModules_obeyDependencyDirection (runtime test tier) | ARCH | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-001 — bounded queue and overload contract | Peer inbound queue is bounded and overload is explicit | ReplicaInboxBackpressureTest#fullPeerInbox_reportsBackpressureInsteadOfSilentlyDroppingMessage (FAILING) | BOUND | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-002 — bounded queue and overload contract | Peer outbound queue is bounded | PeerTransportIntegrationTest#boundedAeronOutboundRejectsOverflowAndCloseFailsPending | BOUND | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-003 — bounded queue and overload contract | Pending writes are bounded | TypedWriteIntegrationTest#serverPendingWriteLimitReturnsBackpressure | BOUND | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-004 — bounded queue and overload contract | Pending reads are bounded | StateStripeTest#queuedQueriesAreBoundedAndCancelledWorkReturnsItsCredit (internal unit) | BOUND | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-005 — bounded queue and overload contract | Apply scheduling is bounded | TypedWriteIntegrationTest#hotGroupYieldsStripeToOtherGroupAfterBoundedDrain | BOUND | ARCHITECTURE_GATE |
| HyperRaft original goals | HR-BOUND-006 — bounded queue and overload contract | Overload returns explicit backpressure | PeerTransportIntegrationTest#boundedAeronOutboundRejectsOverflowAndCloseFailsPending | BOUND | ARCHITECTURE_GATE |

Total: 109 gates; ACTIVE_GATE=72, FUTURE_GATE=25, ARCHITECTURE_GATE=12.

`PERFORMANCE_GATE` is intentionally deferred: no benchmark, allocation benchmark, or IO performance test is created or run in this stage.

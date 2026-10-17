# Aeron discipline matrix

Source keys refer to [pinned upstream material](reference-sources.md). Aeron defines what `offer` and `poll` do; HyperRaft must decide whether to retry, queue, or fail an admitted message based on its own correctness contract.

| Gate | Upstream scenario | HyperRaft assertion | Current executable evidence / gap |
|---|---|---|---|
| AERON-001–005 | A1 `PublicationTest` negative-result cases; A4 `Publication.offer` contract | Only a positive offer position is accepted. `BACK_PRESSURED`, `NOT_CONNECTED`, `ADMIN_ACTION`, `CLOSED`, `MAX_POSITION_EXCEEDED` never become silent success. | Real Aeron acceptance covers successful send and unconnected timeout. `AeronOfferDisciplineTest` forces retryable and terminal offer codes through the adapter's bounded send queue. |
| AERON-006–007 | A1 backpressure; A4 application retry policy | Outbound capacity is bounded. Accepted retry work eventually sends or completes with explicit failure. | Existing bounded outbound test covers overflow; `AeronOfferDisciplineTest` covers pressure recovery and explicit timeout with credit return. |
| AERON-010 | A2 `FragmentedMessageTest#shouldReceivePublishedMessage` | A large valid HyperRaft frame is reassembled once with exact bytes. | Typed-write large payload acceptance checks business bytes. `AeronDisciplineAcceptanceTest#backpressuredFragmentedMessageBlocksFollowingDeliveryUntilCapacityReturns` separately verifies peer fragmentation with admission pressure. |
| AERON-011–013 | A2 and A4 | Malformed frames never enter consensus; stream order is preserved; oversized messages fail or arrive intact. | `AeronDisciplineAcceptanceTest#malformedAndUnknownFramesAreRejectedAndSubsequentPublicationRetainsOrder` checks rejected frames and ordered delivery; the typed-write large payload case covers exact payload/rejection behavior. |
| AERON-014 | A4 resource lifecycle | Shutdown settles pending sends; no permanently pending client future. | Existing peer transport close test and typed-write shutdown test. |
| ARCH-001–003 | Aeron client concurrency and agent model in A4 | Single writer for protocol state; poll callbacks hand off ownership; StateMachine apply/query serialized per Group. | ArchitectureBoundaryTest, ReplicaElectionPersistenceTest, ReplicaInboxBackpressureTest, StateStripeTest and the query/apply barrier acceptance cover mapped owner boundaries. This is not an exhaustive race proof. |
| BOUND-001–006 | A1/A4 pressure model plus HyperRaft goals | Inbound, outbound, pending write/read, and apply work have explicit limits and overload result. | `ReplicaInboxBackpressureTest` and real-Aeron fragmented retry acceptance now verify explicit inbound backpressure and ordered retry. Other bounded-resource tests remain mapped in the inventory. |

Real Aeron means embedded `MediaDriver`, `Aeron`, UDP/IPC publications and subscriptions are actually used. `RaftClusterHarness` uses the repository's existing real-Aeron `ClusterHarness`. A deterministic test adapter may add forced offer results and packet faults, but cannot replace these integration checks.

The [inventory](reference-test-inventory.md) owns exact mappings; the
[generated report](gate-results.md) owns execution results. Implemented
fault and fragmentation cases are no longer future adapter work.

InstallSnapshot uses the same bounded peer transport: at most one 32 KiB chunk
is in flight per follower. `SnapshotFaultAcceptanceTest` injects a failed send
before acceptance and verifies retry without advancing the offset; other cases
exercise delay, duplicate delivery, partition, and follower restart. The
transport's own negative-offer and fragmentation behavior remains covered by
the Aeron gates above.

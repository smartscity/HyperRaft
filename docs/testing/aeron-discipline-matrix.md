# Aeron discipline matrix

Source keys refer to [pinned upstream material](reference-sources.md). Aeron defines what `offer` and `poll` do; HyperRaft must decide whether to retry, queue, or fail an admitted message based on its own correctness contract.

| Gate | Upstream scenario | HyperRaft assertion | Current executable evidence / gap |
|---|---|---|---|
| AERON-001–005 | A1 `PublicationTest` negative-result cases; A4 `Publication.offer` contract | Only a positive offer position is accepted. `BACK_PRESSURED`, `NOT_CONNECTED`, `ADMIN_ACTION`, `CLOSED`, `MAX_POSITION_EXCEEDED` never become silent success. | Existing peer transport test covers successful send and bounded rejection; new `AeronDisciplineAcceptanceTest` covers unconnected timeout and outbound credit return. Other negative result codes still need deterministic publication adapter cases. |
| AERON-006–007 | A1 backpressure; A4 application retry policy | Outbound capacity is bounded. Accepted retry work eventually sends or completes with explicit failure. | Existing bounded outbound test covers overflow; sustained pressure then recovery is missing. |
| AERON-010 | A2 `FragmentedMessageTest#shouldReceivePublishedMessage` | A large valid HyperRaft frame is reassembled once with exact bytes. | Existing large command payload test checks end-to-end payload; an explicitly fragmented peer frame test is missing. |
| AERON-011–013 | A2 and A4 | Malformed frames never enter consensus; stream order is preserved; oversized messages fail or arrive intact. | New `AeronDisciplineAcceptanceTest#malformedFrameIsRejectedAndSubsequentPublicationRetainsOrder` checks rejection and ten ordered frames through real Aeron; existing typed-write large payload test covers the size boundary. Explicit fragmentation remains open. |
| AERON-014 | A4 resource lifecycle | Shutdown settles pending sends; no permanently pending client future. | Existing peer transport close test and typed-write shutdown test. |
| ARCH-001–003 | Aeron client concurrency and agent model in A4 | Single writer for protocol state; poll callbacks hand off ownership; StateMachine apply/query serialized per Group. | Existing runtime and query tests give partial behavioral evidence. No complete static dependency/ownership gate yet. |
| BOUND-001–006 | A1/A4 pressure model plus HyperRaft goals | Inbound, outbound, pending write/read, and apply work have explicit limits and overload result. | New `ReplicaInboxBackpressureTest` exposes a real inbound silent-drop gap. Existing peer transport, state stripe and typed-write tests cover several other limits. |

Real Aeron means embedded `MediaDriver`, `Aeron`, UDP/IPC publications and subscriptions are actually used. `RaftClusterHarness` uses the repository's existing real-Aeron `ClusterHarness`. A deterministic test adapter may add forced offer results and packet faults, but cannot replace these integration checks.

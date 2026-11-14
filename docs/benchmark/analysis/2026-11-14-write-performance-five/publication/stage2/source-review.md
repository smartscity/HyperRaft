# Stage 2 independent source review

Status: **PASS — static source review; no blocking defect identified in the reviewed scope.**

The reviewer inspected the Stage 2 working-tree changes relative to `c36cac6`, including new untracked implementation and test files. This review did not execute Gradle, Java tests, a build, or a Benchmark. Executed validation belongs to the separate Stage 2 gate evidence; source inspection is not a claim of runtime correctness or measured benefit.

## Scope and findings

| Area | Source finding | Assessment |
|---|---|---|
| Core `LogEntry.copyPayloadTo` | Constructor and getter defensive copies remain. The copy method checks remaining capacity before writing, advances by the payload size, and does not retain the caller's buffer. Heap/direct targets and caller mutation are covered in the added test source. | PASS |
| Runtime `ReplicationEncoding` / `RaftPeerCodec` | The prepared representation preserves the v3 header, entry kind codes, lengths and payload ordering. The independent fixed hexadecimal fixture covers DATA, NO_OP and CONFIGURATION. Construction validates entry/payload bounds. `Replication` copies its list, and each retained `LogEntry` owns immutable payload bytes, so deferred encoding does not depend on the caller's mutable array/list. | PASS |
| `PeerHeader`, `PayloadEncoding`, `PeerProtocolCodec` | Header fields remain immutable and no wire fields are added. The encoding captures lengths and encoded identities. A capacity-bounded payload slice prevents an encoder from clearing its buffer and writing into the next frame; successful writes must consume the declared position/limit. The envelope restores the destination byte order. Custom payload implementations must honor the documented immutable, repeatable, nonblocking ownership contract. | PASS |
| `PeerTransport.sendEncoded` compatibility | Existing providers retain their original `send` implementation through the default materializing adapter. The direct path is an additive capability; original `PeerMessage` construction/access retain defensive copies. | PASS |
| Runtime real replication entry | `ReplicaPeerChannel.replicate` uses prepared encoding, and the Leader turn test verifies that the real output selects this path. Acceptance, durable-prefix qualification, term handling and Apply are not moved into the encoder. | PASS |
| Aeron admission and lifecycle | Prepared sends use the existing bounded outbound queue, original deadline, completion future and frame owner. The original `send` path still checks the stopped transport before preparing a message. Retry, close, failure and lease handling remain shared with the existing implementation. Both claim and fragmented publication paths have native transport test coverage in the reviewed test source. | PASS |
| Storage `LogRecordCodec` | The only Stage 2 storage change replaces the defensive getter's temporary array with length plus copy-to-target. Record fields, payload bytes, CRC input, force order and durable publication remain unchanged by this diff. No new storage format or batching behavior is introduced here. | PASS |
| SBE caller-target API | `TargetCommandCodec` extends rather than replaces the byte-array API. SBE sizing validates bounds; target encoding rejects insufficient/read-only storage before writes, uses invocation-local body/header views, and advances caller position only after successful encoding. No shared mutable flyweight or retained scratch is added. | PASS |
| Actual account schema | Generated schema 4201/v1 maps the existing normal Request and direct Result, with 32-byte requests and 41-byte results. Fixed fixtures, invalid identity/version/length/status, concurrency and unsupported-command cases are represented in test source. Legacy selection remains the default and is not inferred from stored bytes. | PASS |
| H/J integration and restart | The same account codec factory is wired into both account targets and both matrix fleets. Native target and orderly restart/replay tests exercise actual H/J business results, rather than codec-only mocks. This static review does not assert those tests were executed. | PASS |

## Scope limits

1. **Caller-target support is not end-to-end zero-array execution.** The new `TargetCommandCodec` methods are directly exercised by tests, while current production Server/Client and Benchmark call sites still use `encode` / `encodeResult` and receive final `byte[]` values. Actual account SBE is wired into both engines, but this does not establish a zero-allocation business path or end-to-end zero GC. The prepared Raft replication path is separately wired into real production output.
2. **Account SBE diagnostic correlation is a separate boundary.** At the time of this review, `AccountStageTrace.request()` recognized the legacy fixed command header. The registered SBE comparison explicitly requires agent-free cases, so this does not block that population. Direct SBE plus the legacy stage diagnostic entry cannot be treated as a valid 1–12 correlated report. A fail-fast guard was assigned to the Benchmark owner; its later implementation is outside this review snapshot and must be verified separately.

## Nonblocking test gaps

- Add a custom `PayloadEncoding` that writes part of a payload and then throws, checking claim abort and fragmented-offer lease/credit cleanup separately. Existing finally-based cleanup was inspected, but the reviewed failed-claim test uses an invalid claim backing view rather than this new encoder-failure case.
- Add an SBE adapter that writes body bytes and then throws, verifying that caller position and byte order remain unchanged and a later call still succeeds. The new interface explicitly permits partial byte mutation on adapter failure; it does not permit publishing success or advancing caller position. The implementation's final position update is correctly after successful encoding, but this failure contract lacks a direct target-path test in the reviewed snapshot.

These are bounded verification improvements, not identified functional defects. No claim is made that source review proves protocol safety or that Stage 2 achieves any latency, CPU or allocation target.

## Reviewer actions

- Read-only inspection of the requested production changes, owning API contracts, and relevant new/existing test source.
- No production or test edits by this reviewer.
- No Gradle, Java test, build or Benchmark execution by this reviewer: **NOT RUN**.
- This review document is the sole file written for the review task. The root task owner handles validation reconciliation and commit.

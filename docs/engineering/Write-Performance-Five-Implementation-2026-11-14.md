# Five ordered write-performance changes — implementation and evidence

## Authorization, baseline and limits

On 2026-11-14 the user approved implementation of the first five changes in the
[performance plan](Write-Path-Performance-Plan-2026-11-14.md), in order and with
separate validation, followed by a completed GitHub Actions comparison against
pre-change HyperRaft and JRaft. Historical reports remain immutable. The new report
must contain Chinese/English overview, positions 1–12 and substeps, E2E/P99, CPU
and allocation. First qualify parity, then Mean ≤ JRaft/2 with P99 ≤ JRaft, for
each workload separately. This is authorization to implement and measure, not a
claim that either performance target is achievable or achieved.

Baseline is `c61ec77c4c78f4c81acca74680f715533ad7de3d` (production equivalent to
`6739eb622fac7f9d0dcf5053389494b4eb43dacb`). Commit, Apply, term, failure and durable
publication semantics and production-default per-peer window/batch limits remain
unchanged. The new common measurement matrix aligns effective peer windows and
the actual JRaft body-size limit across all checkpoints. This harness fairness
correction is separate from S5-D2 and cannot be attributed to its production change.
Unified WAL remains a separate [DESIGN_CHANGE_REQUIRED review](Unified-WAL-Independent-Review-2026-11-14.md), not implementation
in these five changes. Pooled log-payload ownership is also outside the compatible
copy-to-target work. No merge, tag, release or deployment is authorized.

## Sequential checkpoints

| Stage | Implemented responsibility | Checkpoint | Verification | Timed comparison |
|---|---|---|---|---|
| BEFORE | Unchanged production baseline | c61ec77 | Prior evidence only | NOT RUN in this task |
| S1 | Seal turn intentions; start idle storage; final peer pump | c36cac6 | PASS: focused 42; Runtime 237 | NOT RUN |
| S2 | Copy to target and immutable outbound encoding; explicit paired account SBE | 1fbfea2 | PASS: 148 unique focused tests; final affected 48 rerun | NOT RUN |
| S3 | Bounded batch staging and metadata scratch with original bytes/force order | b33988e | PASS: Storage 92 + Server 14 + real-entry integration 39 | NOT RUN |
| S4 | Endpoint-owned shared network/protocol duty and bounded ready scheduling | 7cb2363 | PASS: Runtime 256 + Server 32 + integration 203; Transport/Aeron 89 | NOT RUN |
| S5-D1 / H_NOTICE | Useful terminal notices; repeat publication after consumed invalidation; registration-failure cleanup | fed249f | PASS: Server 51 + affected Runtime 14 + typed integration 43 | NOT RUN |
| S5-D2 / H_AFTER | First-terminal receipt delivery on existing result lanes | This checkpoint commit | PASS: Server 60 + typed integration 44 | NOT RUN |

Each production checkpoint is built and validated before the next stage. Common
benchmark/probe code is frozen separately and used for all runtime checkpoints.
The primary comparison retains the same account codec; actual account SBE is a
separate same-schema paired comparison so changed business representation cannot
be misreported as an engine-only improvement. Request sizes must remain visible.

## S1 ownership and patterns

`LeaderProgressBatch` retains commit/send intentions. `LeaderReplicationFlow`
seals those intentions and separately performs a bounded final peer pump.
`OrderedStorageQueue` retains FIFO/coalescing, durable execution and receipt
credits. `ReplicaAgent` only orchestrates this order; no new mutable state,
public interface, pool, queue, format or protocol type is introduced.

| Problem | Pattern decision | Reason |
|---|---|---|
| Separate qualified intentions from execution | Reuse existing bounded Pipeline and progress owner | Keep commit admission inside the storage submission scope, then permit disk/network overlap |
| Completion and window progress | Reuse existing queue/session/budget policies | Productive final work propagates; blocked W1 is not artificial progress |
| New State/Strategy/Factory | Not introduced in S1 | There is no new lifecycle or policy variation; new abstractions would duplicate existing ownership |

Real-entry regression adds a transport-handoff hook to the existing test fixture,
not production. The held storage executor exposes whether storage has already
been scheduled and can complete before the final peer handoff returns. It is a
correctness ordering test, not a measurement of real concurrent I/O speed.

Before the production change, 13 real-entry cases ran with exactly three expected
failures: storage had not been scheduled before handoff; send failure occurred
before the intended independent durable completion; rejected storage submission
had already sent replication. Ten existing cases passed. The sandbox first
blocked Gradle's cache lock before tests ran; that NOT RUN log is retained apart
from the actual regression failure. Evidence currently lives under ignored
`benchmark-results/write-performance-five-20261114/stage1/before/` and will be
published with the final report.

After-change five-suite focused verification: 42 tests, zero failures/errors/skips.
Full Runtime verification: 237 tests, zero failures/errors/skips; BUILD SUCCESSFUL
in 3m19s. Independent source review passed: no new owner state or format,
same-turn intentions/fusion retained, real final-pump progress propagated and
post-I/O send failure drains through existing termination. Full clean build,
integration, catalogue gates, native observer qualification and timing remain
NOT RUN at this checkpoint. Probe compatibility must retain old `finishTurn`
coverage and add `sealTurnIntentions` / `pumpReadyPeers` for this source.

Local receipts and XML are retained under the ignored stage1 evidence directory;
[committed stage1 evidence](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage1/after/runtime-receipt.json)
contains the complete Runtime suite evidence and the pre-change failures.

## Measurement and publication gates

Before timing, qualify complete runtime builds, typed business results, durability,
probe closure, native fixture coverage and bounded evidence export. Preserve old
SENT meanings when payload encoding moves to the transport worker; independently
correlate enqueue, actual encoding and positive local publication. Publication is
not a wire timestamp or a peer durable acknowledgement. Missing cross-thread or
retry identity stays UNKNOWN, never zero.

Use within-run controls, rotated repetitions and agent-free E2E/resource metrics.
Do not add overlapping intervals or percentiles. Compare each cumulative stage
to its predecessor and to the unchanged baseline, then compare final H to J.
A stage that improves one marker while worsening E2E/P99/CPU is not adopted as a
performance success. Preserve fixture failures, partial runs and regressions.
The primary matrix is eight variants × three profiles × three rotated repetitions
(72 steady cases), plus 12 cold requests. D1 and D2 have separate checkpoints,
so useful notices and immediate receipt delivery can be assessed independently.
A separate same-schema SBE pair uses two engines × two agent-free workloads ×
three repetitions (12 cases). Total: 96 cases; steady/cold/SBE budgets are
7,200 / 600 / 1,260 seconds, total 9,060 seconds. Three rotations of eight versions
cannot exactly balance positions: position sums are 13 or 14, the minimum
possible imbalance, and must be disclosed in the report. There are no automatic
timed retries. Export has an explicit version allowlist and bounded 8 GiB raw /
512 MiB compressed / 768 MiB log limits; a non-timed round-trip preflight must
pass before measurement.

## S2 ownership, compatibility and evidence

`LogEntry` retains its private payload and defensive constructor/getter copies;
`copyPayloadTo` copies directly into a caller-owned JDK buffer. An immutable
`ReplicationEncoding` captures immutable log entries and request identity.
Transport's `PayloadEncoding` Strategy and `PeerHeader` value object allow Aeron
to encode directly into its existing claim or frame lease. The old `PeerMessage`
API and `PeerTransport.send` remain; the default `sendEncoded` Adapter materializes
a legacy message for providers without the prepared capability. Outbound credits,
retry/deadline, shutdown and claim commit/abort ownership remain unchanged.

The optional `TargetCommandCodec` extends the byte-array API rather than replacing
it. Account request/result SBE mappings use invocation-local generated flyweights;
both benchmark engines choose the same explicit codec factory. LEGACY is the
primary comparison default. Schema 4201/version 1 has SHA-256
`8280aa1e99526e8547e529736bbd9876611c7ad554ae359a47aa45de97bbf089`.
SBE requests/results are 32/41 bytes versus the normal legacy 29/41 bytes;
legacy padding is reported at its actual size. SBE precomputed requests and
incompatible stored data fail explicitly. Ordinary business APIs still exchange
the final byte array; this stage does not implement pooled payload ownership or
claim whole-path offheap/zero-GC behavior.

[Focused evidence](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage2/manifest.json)
contains logs, XML and summaries: 148 unique tests passed, zero failures/errors/skips,
including original bytes, heap/direct offset bounds, legacy SPI, real Aeron and
both engines reopening the original logs with a new account state machine.
The final affected Runtime/Aeron/account suites reran 48 tests successfully; those
48 are a subset, not 196 unique tests. The first configured Gradle attempt omitted
`-PincludeBenchmark=true` and stopped before tasks; its NOT RUN log is retained.
The successful tasks compiled their dependency graph. Full clean build, full
Runtime/Server regression and timed Benchmark remain NOT RUN at this checkpoint.

Independent static review found no blocking compatibility or ownership issue.
Caller-target business encoding remains an optional capability; the real business
API still returns its final byte array. Custom payload/adapter failure injection
would strengthen direct new-interface coverage; existing lifecycle finally paths
remain in place. SBE timing is agent-free because the old per-request association
understands LEGACY headers only; common diagnostic entrypoints must reject an
unsupported SBE trace rather than emit an incomplete 1–12 comparison.

The old SENT event remains unchanged. Because encoding now executes on the
transport worker, common diagnostics must separately correlate actual encoding
and successful local publication, without calling outbound admission a wire send.

## S3 ownership, compatibility and evidence

`LogWriteBuffers` owns a fixed pool and each exclusive `Lease`; `HostedLogs`
owns four 64 KiB heap slots for the entire node. Initial and dynamic Group logs
borrow that same pool through immutable `FileLogStorageOptions`. Existing public
constructors preserve standalone behavior with one locally owned slot. A waiting
acquisition is counted before it waits; premature close rejects without changing
pool state. No pool monitor covers I/O, no buffer is permanently assigned to an
idle Group, and no new executor or allocation fallback is introduced.

The writer encodes consecutive original records into one borrowed target and
fully consumes each chunk before returning the lease. The original DATA force
follows, then segment indexes, then journal write/force and immutable durable
metadata publication. A 32-record normal batch that fits the target makes one
adapter write in the deterministic fixture; 32 maximum payloads still need 32
chunks. These assertions do not count physical OS syscalls. Every original force
boundary, 32-record physical batch limit, CRC and persistent format is retained.
The journal owns one 52-byte scratch and preserves immutable Cursor publication.

[Independent source review](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage3/source-review.md)
passed. Complete Storage/Server verification has 106 distinct passing tests
(92 Storage, 14 Server), zero failures/errors/skips. Storage was rerun after adding
reviewed tests for invalid tail entries beyond chunk/32-entry boundaries, incomplete
metadata writes and scratch reuse. This supersedes the initial 89 Storage result;
results are not summed across reruns. Original sandbox NOT RUN and actual logs/XML
are retained. All 39 real typed-write integration tests then passed, giving 145
S3 production tests with zero failures/skips. An additional work-in-progress
common-harness native probe fixture passed separately (four actual messages,
two committed claims and two positive offers); its exact source/digests are
retained and do not qualify a later harness. Full clean build and timed
Benchmark remain NOT RUN at this checkpoint.

Four slots can introduce storage-worker waiting under contention. The code still
allocates leases, CRC objects and immutable publication values; no zero-GC or
latency/CPU/allocation improvement is asserted without the hosted measurement.
The [A2 execution design](Write-Performance-A2-Implementation-Design-2026-11-14.md)
is ready for the next stage; no A2 production code is included in S3.

## S4 ownership, compatibility and evidence

One `ProtocolShard` now composes bounded Aeron input, ready/due Replica turns and
bounded publication for a Server endpoint on the existing node executor. Storage,
State Apply and client-result lanes remain separate. `ReplicaSchedule` owns one
ready ticket and indexed timer per registered Replica; protocol owners retain
their authoritative eligibility/deadlines. `ReplicaDispatchGeneration` and
`AeronPeerGeneration` isolate old tasks and callbacks from replacement lifetimes.
Legacy provider/start compatibility remains; new driven ownership is single-use.

`PeerTransportRelease` separates successful native close from execution exit.
`ServerLifetime` owns startup, close and entered-hosting transitions, while
`ServerLifecycle` composes resource operations outside monitors. Owner/reentrant
close cannot wait for itself; one finalizer uses the existing bounded admin lane.
Execution exit and accepted storage drain are independently required before
resources, logs or the hosting lease are released. No executor, per-Group thread,
wire/persistent format or new success rule was introduced.

Independent reviews corrected two possible Snapshot busy loops and three lifecycle
failure edges before acceptance: repeated synchronous failed sends, ineligible old
Append timers during Snapshot, monitor-held shutdown waits, unexpected legacy
Dispatcher death and a throwing wake callback skipping the exit check. Snapshot
failure retry uses the existing heartbeat interval from each attempt; chunk ACK
timeout, request qualification, term and flight cleanup remain unchanged.

[Stage 4 evidence](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage4/final-summary.json)
contains the final combined Runtime 256 + Server 32 + integration 203 tests:
491 PASS, zero failures/errors/skips, BUILD SUCCESSFUL in 18m21s. Transport/Aeron
separately passed 89 unique tests against unchanged final bytecode, giving 580
unique stage tests. Repeated/pre-review suites are not added. All four architecture
boundary tests passed. The two independent source reviews and the root combined
ownership review found no remaining blocker in the reviewed scope.

The original sandbox NOT RUN, fixture failures and corrected runs remain in the
publication directory. The legacy close fixture initially waited before allowing
its queued task to exit; it now proves that close waits for actual task exit.
No cancellation-based shortcut was introduced. Full clean build/catalog gates and
final common-harness/native qualification remain separate Actions obligations.
Timed Benchmark remains NOT RUN; no latency, CPU or allocation gain is asserted.

## Architecture and design-pattern completion

D1 preserves result/receipt ownership and adds a package-private typed
registration failure so an append already attempted cannot be misclassified as
admission backpressure. It also fixes an independently reproduced lost notice:
publication memory no longer suppresses actual Apply after an earlier consumed
invalidation. Mailbox coalescing and unique terminal removal remain separate.
The [D implementation design](Write-Performance-D-Implementation-Design-2026-11-14.md)
and [checkpoint evidence](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d1/verification.md)
record 108 final scoped passing executions, retained prior failures and two
read-only reviews.

D2 preserves these owners and delivers each successfully retired receipt outside
the monitor before examining the next. Ready and deadline paths share the terminal
limit and common tail wake; 64 examinations per selected Group and 16 selections
per turn remain unchanged. The old first-response regression failed with 24 pending
instead of 31, then passed after D2. Final scoped validation passed independently:
60 Server + 44 real typed integration executions, zero failures/errors/skips.
[Its evidence](../benchmark/analysis/2026-11-14-write-performance-five/publication/stage5-d2/verification.md)
includes the prior failure, fixture correction, exact source hashes and root's
read-only review. D2 adds no worker or queue; slow callbacks may still block their
result lane, and per-receipt monitor frequency may cost CPU. The combined full
build and timed adoption remain pending.

Each stage must update its owning API/flow document, review owner/lifecycle,
bounds and dependency direction, and run relevant normal/boundary/failure tests.
Implementation review and performance acceptance remain separate. Current overall
status: IN PROGRESS; no new Benchmark outcome or target attainment is claimed.

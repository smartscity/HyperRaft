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
publication semantics, per-peer window and batch limits remain unchanged.
Unified WAL remains a separate DESIGN_CHANGE_REQUIRED review, not implementation
in these five changes. Pooled log-payload ownership is also outside the compatible
copy-to-target work. No merge, tag, release or deployment is authorized.

## Sequential checkpoints

| Stage | Implemented responsibility | Checkpoint | Verification | Timed comparison |
|---|---|---|---|---|
| BEFORE | Unchanged production baseline | c61ec77 | Prior evidence only | NOT RUN in this task |
| S1 | Seal turn intentions; start idle storage; final peer pump | This stage commit | PASS: focused 42; Runtime 237 | NOT RUN |
| S2 | Copy to target and immutable outbound encoding; explicit paired account SBE | PENDING | NOT RUN | NOT RUN |
| S3 | Bounded batch staging and metadata scratch with original bytes/force order | PENDING | NOT RUN | NOT RUN |
| S4 | Endpoint-owned shared network/protocol duty and bounded ready scheduling | PENDING | NOT RUN | NOT RUN |
| S5 | Useful terminal notices and one-receipt delivery on existing result lanes | PENDING | NOT RUN | NOT RUN |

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
The primary matrix is seven variants × three profiles × three rotated repetitions
(63 steady cases), plus 12 cold requests. A separate same-schema SBE pair uses two
engines × two agent-free workloads × three repetitions (12 cases). Total: 87 cases;
steady/cold/SBE budgets are 6,300 / 600 / 1,260 seconds, total 8,160 seconds.
There are no automatic timed retries. Export has an explicit seven-variant
allowlist and bounded 8 GiB raw / 512 MiB compressed / 768 MiB log limits; a
non-timed round-trip preflight must pass before measurement.

## Architecture and design-pattern completion

Each stage must update its owning API/flow document, review owner/lifecycle,
bounds and dependency direction, and run relevant normal/boundary/failure tests.
Implementation review and performance acceptance remain separate. Current overall
status: IN PROGRESS; no new Benchmark outcome or target attainment is claimed.

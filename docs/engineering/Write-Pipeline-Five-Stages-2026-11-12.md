# Five-stage write-path optimization and evidence plan

Status: IMPLEMENTED AND VERIFIED; local and Actions correctness PASS; 75 timed
cases COMPLETE with independently reproduced bilingual reports. User authorization: implement the five reviewed structural
changes in order, preserve commit/Apply/term/durability semantics, correct the
observers, then execute Actions and publish bilingual twelve-position reports.
Baseline: `814266c02da33b738078fe6ee0e929b190d058f4` (production identical to
measured `989cc7d`). Historical reports and unrelated worktree changes remain intact.
No merge, tag, release or deployment is authorized.

## Objects and ownership before implementation

| Stage | Owning object and responsibility | Invariants and boundary |
|---|---|---|
| 1 | OrderedStorageQueue controls idle consumer submission | Only APPEND may wait for the owner's batching scope; COMMIT starts the existing serial consumer promptly, preserving FIFO |
| 2 | A cohesive commit-progress owner manages desired, durable and outstanding commit work | Owner certifies term/quorum/local durability; bounded pending targets and completion retention; receipt reclamation is separate from disk progress |
| 3 | Replica owner-turn policy distributes bounded completion, ACK and admission work | One owner, explicit control barriers, shared managed workers, no per-Group thread, no mid-transition interruption |
| 4 | Codec and transport-owned frame/buffer leases manage encoded bytes | Preserve wire and public defensive-copy contracts; bounded storage, release on success/failure/timeout/close, no Agrona in Core |
| 5 | Typed storage work and LogStorage's durability implementation combine compatible publication | Candidate already certified and locally durable; data force before metadata force; Apply only sees forced commit; standalone flush when no append follows |

ReplicaRuntime/Server remain orchestrators. State and behavior protecting the new
commit bounds belong together rather than as additional fields on those facades.
The existing guarded journal format is retained; this plan does not remove a force
boundary without a replacement that provides the same recovery guarantee.

## Pattern opportunities

| Problem | Pattern | Decision |
|---|---|---|
| Commit target, bounds and publication lifetime | Domain object / explicit lifecycle | Adopt a dedicated commit owner rather than expanding ReplicaAgent |
| Safe mergeable persistent operations | Typed Command / composition | Reuse StorageWrite, replace opaque commit actions with explicit identity where needed |
| Fair protocol progress | Policy object | Encapsulate guaranteed work opportunities and budget; no tunable strategy family without a second algorithm |
| Buffer reuse and completion | Resource owner / Adapter | Confine leases to existing codec/transport boundary and managed lifetimes |
| Observer boundary repair | Existing observer advice and reducer | Keep protocol state free of diagnostics; preserve historical parent timings and version new child observations |
| Assembly and shared workers | Existing Factory/Assembler | Reuse; no new executor family or per-Group pool |

## Ordered execution and acceptance

Each stage receives a separate source checkpoint after focused correctness passes.
Parallel read-only design and observer work do not reorder production stages.
The final full Java/native gate must qualify the combined snapshot before timing.
Stage tests cover ordinary progress, bounds, backpressure, FIFO callbacks, failure,
shutdown and relevant term/control barriers. No successful callback may precede
its required force, revive after stop, or transfer failure ownership silently.

Observer repair retains old parent positions 1–12 and historical child markers.
A separate batch timestamp, captured before per-request observer work, supplies
corrected child spans. Schema/version and complete request closure are required.
Both runtime baseline and candidate use the same qualified current harness.

## Planned measured comparison

Use the existing normal-account harness and GitHub-hosted Ubuntu/Java 21 setup:
W1, 32 entries, 49,152-byte RPC bound, synchronous durability, shared account
history, real Apply results. Compare baseline and stage checkpoints with JRaft
1.4.1; keep complete runtime distributions and verify dependency digests. Fixed
empty/history populations use 4096 requests and 64 inflight after 512 warmup;
diagnostics use 2048 requests after 512 warmup. Use three rotated repetitions.
Retain agent-free CPU/allocation/GC measurements; never attribute process totals
to individual stages. Cold first writes remain a separate population.

The [execution contract](Benchmark-Five-Structural-Stages-2026-11-12.md) and pinned
request fix 63 steady cases plus 12 cold first writes, with 3600 + 600 seconds of
timed execution and no automatic retry. Failed histories, missing markers, source drift, observer failure
or exhausted budget invalidate affected evidence; no automatic timed rerun.
Reports begin with E2E/CPU/allocation and resource-position charts, then all twelve
positions and child spans, particularly 1/9/10. Mark unknown causal shares and
non-equivalent JRaft substeps; do not add overlapping spans or percentiles.

## Stage evidence

- Stage 1: PASS focused Runtime gates (18 tests, zero failures/errors/skips). Idle COMMIT starts before owner-turn end; APPEND batching, FIFO callbacks, rejection and shared-worker isolation remain covered. Architecture/pattern review: existing queue owns this policy; no new state, API, thread or persistence format. Full-suite and timed acceptance remain pending.
- Stage 2: PASS focused Runtime gates (54 tests, zero failures/errors/skips). CommitProgress bounds retained receipts at 32 and admits a new commit after physical completion without waiting for the prior owner callback. Typed commands retain quorum ownership on the protocol owner and validate the durable target/term on the I/O consumer. Tests cover credits, FIFO identity, rejection, failure, stop, exclusive barriers and election persistence. Architecture/pattern review: cohesive receipt owner and typed Command; no persistence/wire format change. Pending target coalescing is reserved for stage 5.
- Stage 3: PASS focused Runtime gates (88 tests, zero failures/errors/skips). Reusable 8/8/1 alternating rounds retain 32/32/4 total bounds and a 250-microsecond deadline. A shared ready signal covers storage and successful inbox ingress. Tests cover paused/expired budgets, bounded quotas, wake-before-park permits, stop cleanup, peer/control barriers, storage failures, elections, overlap and snapshots. One prior single-turn callback assumption failed and was corrected with owner-only bounded collection; original failure evidence is retained below. Architecture/pattern review: budget state has one Policy Object owner, signal has one shared assembly identity, callback bindings are allocated once, and no new worker, protocol API or persistence format is introduced.
- Stage 4: PASS focused/native gates (90 tests: Transport 51, Aeron 21, Runtime peer codecs 5, normal-stage fixtures 6, cold fixtures 7; zero failures/errors/skips). Wire golden bytes, defensive copies, direct-buffer bounds/reuse/cleanup, real small claims and fragmented large offers, claim abort, retry/timeout/cancel/close, callback reentrancy and throwing queue observations are covered. All 932 Java/build inputs matched before and after the final gate. Full clean build and timed acceptance remain pending; [exact evidence](../benchmark/evidence/2026-11-12-five-stages/stage-4/gate.json) records task execution versus unchanged UP-TO-DATE results.
- Stage 5: PASS focused Runtime/Storage gates (100 tests: 87 Runtime and 13 Storage, zero failures/errors/skips). Typed targets queue within the 32-receipt bound and adjacent compatible targets share a maximum-target publication; append-only combinations reuse the existing no-op-truncate replaceSuffix path. Real file observations confirm one DATA plus one METADATA force for compatible append/commit work. Gates cover FIFO/exactly-once callbacks, duplicate/term/capacity barriers, immutable executing batches, failure/stop, actual force failures and isolated child-JVM crash recovery. A real ApplyCoordinator fixture confirms durable maximum Apply may precede the last owner receipt callback. The prior serial-commit intermediate-index assertion and original failure evidence are retained. Architecture/pattern review: cohesive CommitProgress and immutable typed Command composition; no new public storage API, persistent/wire format or thread. Full combined build/native/Actions and Benchmark remain separately pending.
- Observer/native compatibility: PASS on the combined stage-5 snapshot: six fresh normal/cold/preload fixture populations plus H/J delivery/startup reducers. Seven of 128 normal HyperRaft requests actually enter Apply before their own owner callback; schema 2 preserves this order and closes parent 12. Full historical-checkpoint/current-harness compatibility remains an Actions prerequisite.
- Final local clean build: PASS, 889 test records, zero failures/errors; 202 integration tests passed. Five diagnostics-disabled records in the default test task are intentionally skipped, with their dedicated normal/cold profile tasks executed in the same build. ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0. All 934 Java/build inputs remained unchanged through the 28m56s build; [full evidence](../benchmark/evidence/2026-11-12-five-stages/full-clean/gate.json).
- Actions [43258599799](https://github.com/smartscity/HyperRaft/actions/runs/43258599799): SUCCESS. Fresh clean gate repeats 889 test records, 202 integration tests, zero failures/errors and the five documented default-profile skips; 153/153 gates PASS. Complete pinned-runtime/common-harness compatibility passes before all 63 sustained and 12 cold cases. No timed retry occurred.
- Final publication: 182 Python tests PASS (Actions snapshot: 181). Complete ZIP SHA-256, manifests, JFR/cold reductions, independent fixed/diagnostic arithmetic and eight localized rendered diagrams PASS. Java/build inputs remain unchanged. Reports: [Chinese](../benchmark/analysis/2026-11-12-five-stages/README.zh-CN.md), [English](../benchmark/analysis/2026-11-12-five-stages/README.en.md), [exact publication evidence](../benchmark/analysis/2026-11-12-five-stages/publication/qualification.json).

The final default workload improves mean 20.077→19.379 ms but remains slower than
JRaft at 12.439 ms. History mean improves 12.829→12.586 ms, while P99 regresses
23.637→26.712 ms. Position 10 improves materially; diagnostic position 9's gap is
almost offset by position 12, leaving positions 5 and 1 as the largest diagnostic
net differences. The report does not extrapolate those shares to agent-free E2E.
Stage evidence below retains the status at each historical implementation checkpoint.

## Stage 3 implementation decision

`ReplicaTurnBudget` owns one reusable owner-turn budget: 32 completion receipt
opportunities, 32 eligible head ACK opportunities, four append opportunities and
250 microseconds. Each round reserves at most 8/8/1 respectively. The initial
completion drain belongs to round one; it does not receive a second completion
allowance before that round's ACK/append opportunity. An ordinary inbox drain
reserves one possible append allowance, even when it selects peer/control work.
Unused reservations are conservative, so these limits cannot be exceeded.
Round one gives each category an opportunity after a pause; later rounds must
start before the deadline. Opportunity means one attempt, not guaranteed progress:
head eligibility, capacity and control barriers can still prevent work. A transition already in progress is never interrupted.
Idle-storage control ticks retain precedence. The existing FIFO head eligibility
and `drainAhead` peer/control barriers remain authoritative.

`ReplicaReadySignal` replaces the storage-only signal. ReplicaAssembler shares
one instance between storage and inbox. `beginTurn` binds the actual protocol
owner; successful append/peer/control admission and storage completion only
unpark that owner. Stop clears the reference. The existing dispatcher, shared
executors and protocol mutation owner remain unchanged. Callback bindings and
the budget are allocated once with the agent, not in each turn.

Pattern review before code: use a cohesive Policy Object for rounds/quotas and
reuse the explicit wake signal plus Assembler; no Strategy hierarchy, generic
event bus or new lifecycle state machine is needed. The agent remains an
orchestrator. Method signatures used by existing probes remain stable. Move
`COMMIT_IO_BEGIN` before target validation so storage term lookup belongs to
execution rather than queue wait. Benchmark remains NOT_RUN for this stage.

## Stage 4 implementation decision

`PeerProtocolCodec.Encoding` is a transport-neutral immutable encoding plan. It
validates the existing peer envelope once and writes unchanged bytes into a caller
owned ByteBuffer. PeerMessage continues to clone constructor and public accessor
arrays; only its owning codec can copy the internal payload into a destination.
RaftPeerCodec uses the existing payloadLength accessor for sizing.

`AeronPeerOutbound` owns accepted sends, deadlines, publication reuse and terminal
completion. Its monitor also serializes transport lifecycle operations, retaining
one lock order and allowing completion callbacks to reenter send/close. A returned
future's cancellation does not return the accepted send's resources prematurely.
`AeronFrameSender` owns the claim-versus-offer mechanism: frames no larger than the
actual publication maxPayloadLength write directly to an Aeron claim and commit;
every exceptional exit after a successful claim aborts it. Larger frames use a
retained direct-buffer lease and Aeron's fragmented offer. Retryable codes retain
the accepted send; success still means local publication acceptance only.

`DirectFramePool` bounds active plus idle native buffers to
min(outboundCapacity, 32) slots, each at most the maximum peer frame size
(64 KiB payload + three 1024-byte identities + 26-byte framing). A single 4 KiB
slot is prepared at startup. Growth frees an idle slot before allocating its
replacement, so no temporary old/new overlap exceeds that bound. Exhausted leases
leave accepted sends queued until capacity returns or their original deadline
expires. Success, terminal failure, timeout and shutdown release each lease once;
shutdown explicitly frees native allocations. No new public configuration,
executor, thread, Core infrastructure type or wire version is introduced.

Pattern review before code: adopt an immutable Value Object for encoding, a
Resource Owner for native leases and the existing transport Adapter boundary.
Keep queue/terminal invariants in the outbound owner instead of adding mutable
buffer fields to the transport facade. No Strategy hierarchy or generic pool
framework is needed; one focused sender preserves injectable publication attempts
for native failure-path tests. Architecture/pattern review after implementation:
PASS; the transport facade loses queue and publication state, no Core mutable state
or infrastructure dependency is added, and no new worker or configuration is
introduced. Per-send locking retains admission opportunities between offers.
Terminal cleanup is outside publication retry handling; observer failure cannot
return duplicate credits or leave a future unresolved. Closing publications cannot
skip the new native pool cleanup. The pool accounts for active and idle buffer
capacities, excluding allocator overhead and Aeron's own allocations.

Validation: [stage-4 gate](../benchmark/evidence/2026-11-12-five-stages/stage-4/gate.json),
exact JUnit XML, source-input hashes and all three successful incremental build logs
are retained. The final invocation completed in 1m45s and built installDist. These
native fixtures verify correctness and probe coverage; Benchmark remains NOT_RUN.
Inner Raft payload encoding, public defensive copies and inbound ownership copies
still exist. This change does not claim end-to-end zero-copy or zero-GC.

Stage 3 regression investigation: the second focused run failed one assertion
that required a completed COMMIT and following APPEND receipt to be collected in
one owner turn. `completeBatch` guarantees a first opportunity after the deadline,
not all ready receipts: a slow callback can exhaust the 250-microsecond budget.
The test now allows at most four owner-only turns, executes no additional storage
work during that wait, and asserts commit remains 33 throughout. Durable append,
restart commit 33 and later commit 65 without another ACK remain required. A
separate expired-deadline test proves a ready second receipt is collected later
without repeating I/O. The failing log/XML are retained, not overwritten. These
checks cover the stated behavior, not a proof of complete protocol safety.

## Stage 5 implementation decision

`CommitProgress` retains at most 32 immutable typed commit receipts across queued,
executing and completed states. It derives the highest retained target and rejects
duplicate/decreasing indices or different terms before admission. The existing
legacy opaque-action gate remains serial and opaque actions never merge. Typed
work waits for an opaque tail receipt to be collected, including completed work;
this conservative compatibility boundary needs no hot-path iterator or watermark
rollback state. The
protocol owner first checks `canEvaluateCommit` (RUNNING and no exclusive barrier),
then certifies current-term quorum/local durability, and finally checks the typed
index/term admission gate. A later target cannot mutate a command already taken
by the storage worker. Previously collected targets are covered by the owner's
existing `candidate > durable commitIndex` check.

`StorageWrite.CommitBatch` combines only adjacent compatible typed targets into
one maximum-target metadata publication. `StorageWrite.AppendCommit` composes that
bounded immutable target set with contiguous same-term append work. Selection
under the queue monitor checks command identities and bounds only. The worker
validates every target against the durable last index captured before the combined
transaction and its indexed in-memory term. It calls existing
`replaceSuffix(oldLast, append, maxTarget)` only when append starts at oldLast+1;
the internal truncate is then a no-op. Data forces still precede the metadata
journal force. No storage format, new thread, timer or delayed standalone commit
is introduced. No compatible queued append means an immediate commit-only flush.

Original tickets retain FIFO futures and callbacks. Every original commit target
has one BEGIN/DURABLE marker around the shared operation; append ranges retain
one covering physical BEGIN/DURABLE pair. These spans overlap and must not be
added. Term/index validation is worker execution cost, not disk read I/O. Stop,
fatal failure, exclusive transitions, snapshot and term barriers remain unchanged.

Pattern decision: reuse typed Command composition and the bounded CommitProgress
domain collection. Two immutable composite commands express commit-only merging
and append/commit publication; no mutable cross-thread target, new Strategy family
or duplicated storage algorithm is required. Tests must cover duplicates, bounds,
queued-versus-executing identity, FIFO/exactly-once completion, standalone flush,
real force counts, interrupted data/metadata publication, stop and term barriers.

Stage 5 regression investigation: the first focused run preserved force-before-
commit but invalidated an old test's intermediate commit=33 assumption. Target 65
had already been validated from the later ACK while the first command was held;
bounded typed admission now lets the same worker publication cover both targets.
The updated test requires commit=1 before any force, commit=65 after the single
worker execution and after reopen, and no new ACK/worker execution to reach 65.
Its original failing log/XML remain archived. A real ApplyCoordinator fixture also
shows that the combined durable maximum may be applied after the first receipt
callback but before the last callback. COMMITTED is therefore an owner observation,
not an additional durability prerequisite; production Apply is not delayed to
make observational timestamps appear sequential.

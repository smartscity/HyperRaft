# Normal-write follow-up: five independently verified changes

## Scope and authorization

The user approved sequential implementation and verification of the five changes
in the 2026-10-31 attachment. Base: `52f3728` (runtime measured at `83c9c06`).
Preserve prior reports and unrelated RECORD/SBE edits. No merge, tag, release or
deployment is included. Correctness is separate from performance acceptance;
theoretical 35–50% targets are hypotheses, not results.

## Objects, ownership and compatibility

1. Storage owns a bounded immutable durable replication view, including prefix
   identity. File storage returns MISS without disk I/O or its mutation monitor.
   Runtime retains its single I/O slot and allows only memory replication during
   an explicitly classified Leader APPEND. Destructive storage/term/snapshot
   operations remain barriers. Replication owns batch policy; session owns sends.
2. The shared benchmark account model owns immutable receipt and event history.
   A persistent index/sequence shares unchanged structure; public State inputs
   remain defensively copied. Both engines use the same selectable model, with
   the original model retained for baseline reproduction.
3. The leadership session owns validated remote acknowledgements pending local
   durability. Commit eligibility remains bounded by local durable lastIndex,
   current term and quorum. Stop, reconfiguration and conflict retire claims.
4. A bounded peer window owns request/byte budgets, send cursor, retry identity
   and out-of-order retirement. Default remains one; experimental 2/4/8 require
   correctness evidence before timing. No wire or durable format change.
5. Agent owns bounded continuation order. Inbox owns admission and queued work;
   extraction transfers ownership to the single dispatcher before callbacks run
   outside the monitor. Shutdown must reject or finish every accepted request.

## Pattern candidates

| Problem | Decision | Reason |
|---|---|---|
| Durable memory view | Value Object + Storage port/adapter | Prefix and entries form one validated immutable identity |
| Cache observation | Reuse decorator | Server wrapper must preserve the optional storage capability |
| Account histories | Persistent composite + Strategy | Shared immutable roots and explicit old/new model choice |
| Early ACK / multiple flights | Domain state machine + bounded window | Claims and resource invariants belong together |
| Assembly | Reuse existing factories | No additional workers or per-Group pools |
| Inbox | Reuse typed commands and bounded mailbox | Explicit transfer and failure ownership |
| Scheduling | Bounded policy in existing Agent | No new lifecycle hierarchy or generic scheduler |
| Abstract Factory / Template / Chain / Facade / Specification | Not introduced | No independent family, pipeline, validation or API variation |

## Validation and phase ledger

Each phase receives its own local commit after relevant correctness checks and
architecture/pattern review. No phase gets performance PASS without a matched
experiment. Preserve ordinary writes, force-before-publication, immutable state,
full idempotency/outbox history and success-after-Apply semantics.

| Phase | Falsification checks | Status |
|---|---|---|
| 1 memory replication | Block new append force; old durable prefix still sends. MISS, eviction, poison, truncate/snapshot and recovery boundaries | IN_PROGRESS |
| 2 history sharing | Same requests and initial history for both engines; old roots unchanged, duplicates, failures, snapshots, full ordered history | NOT_RUN |
| 3 early ACK | ACK before local durability cannot commit/apply/succeed; later durability promotes without retransmission; failure/term/conflict invalidation | NOT_RUN |
| 4 window | 1/2/4/8 count and byte bounds; reorder, retries, stale ACK, conflict, snapshot and leadership loss | NOT_RUN |
| 5 continuation/inbox | Handler outside monitor; overload/stop exact completion; bounded progress and multi-Group fairness | NOT_RUN |

Applicable integration and full-build gates run after the isolated checks.
Performance comparisons must use identical fixed work/history and both old/new
shared business models, report E2E and same-request 1+9+12, successful throughput,
rejections, memory and tails. Never sum stage percentiles. Any new timing run must
record case count, budget and invalidation criteria before dispatch.

### Phase 1 implementation review

Added the optional LogStorage capability and immutable prefix/batch value. The
File adapter validates metadata identity, health and destructive generation;
reopen starts cold. Existing 256-entry/1 MiB cache limits and 32-entry/48 KiB
replication policy remain. ObservedLogStorage delegates the capability. Runtime
classifies only Leader append as permitting memory replication; other operations
remain barriers. A bounded peer-queue pass cannot repeatedly recycle misses in
one owner turn. ACK handling remains behind local completion in this phase.

Targeted Gradle tests passed (Storage, Runtime, Replication, Server; 3m05s).
The new real-owner fixture sends old durable entries while the next append task
is held. Real FileLogStorage force-latch tests separately prove nonblocking view
capture, no unpublished entries, destructive-transition MISS, poison failure,
cold reopen and unchanged replacement identities. These are complementary
boundary tests, not an end-to-end network timing result. No format, wire, quorum,
force ordering or client success boundary changes. No new worker or three-field
expansion. Whole-repository clean build and timed Benchmark remain NOT_RUN at
this phase checkpoint.

### Phase 2 implementation review

The benchmark-owned `ReceiptHistory` AVL index copies a logarithmic search path;
`OutboxHistory` copies four bounded 32-reference tree blocks per event. Only final
package-owned immutable implementations bypass State's defensive copying. Public
mutable inputs remain copied. Account balances keep their existing bounded copy.
`AccountHistoryPolicy` is an explicit Strategy shared by both native adapters:
`-Dhyperraft.benchmark.accountHistory=COPY` reproduces the old business model;
`SHARED` is the new default. Reports record the selected model. No Raft schema,
snapshot bytes, receipt retention, capacity, idempotency or result semantics change.

Account and four-way adapter tests passed in 1m03s. New checks compare 2,048
identical mixed-success requests across both models, old roots, retries/conflicts,
byte-identical snapshots, restore and subsequent execution; randomized 65,536-ID
index/outbox checks cross every block boundary and validate capacity and immutable
views. Native account replication/restart and both engine adapter checks remain
included. Allocation and timing improvement are NOT_MEASURED. The first Gradle
attempt omitted the benchmark-module opt-in and failed before task execution;
the corrected command used `-PincludeBenchmark=true` and passed.

Pattern review: domain-owned persistent composites plus explicit history Strategy;
no generic utilities, new dependencies, workers, mutable state bags or protocol
responsibility expansion. The only new StateMachine collaborator is the immutable
policy. Full clean build remains scheduled after all phases.

### Phase 3 contract and verification

`PendingDurableAcknowledgements` owns one payload-free validated claim per peer
(maximum 1,024 peers). The session transfers an early successful response into
that ledger, blocks new sends for that peer, and promotes only after local durable
lastIndex covers the claim. Stop/start, snapshot installation and peer removal
retire claims. Invalid request/term/range responses cannot discard a retryable
request. Only a same-term successful response at the ordinary inbox head may be
observed during a classified Leader APPEND; votes, higher terms, conflicts and
other storage operations preserve ordered barriers. The storage worker still
never handles peer progress. COMMIT storage submission and Apply remain gated.

The ACK timeline now means remote acknowledgement observation; it can precede
local durability. Commit-ready still requires both and no success boundary moves.
The real-owner early-ACK fixture and session tests verify promotion without a new
ACK or retransmission, local-bound clamping, invalid-response retry retention and
epoch-loss cleanup. Performance status remains NOT_RUN.

### Phase 4 window design

`PeerReplicationWindow` owns each peer's bounded ordered request set, retained
bytes, retry deadlines and send cursor. The Session owns effective peers and
local-durability qualification. An ACK for a later request proves its contiguous
prefix, permitting retirement of earlier requests; stale conflicts to retired
IDs are ignored. A valid conflict or partial success clears speculative later
requests and resets sending to confirmed progress. Retries preserve IDs/payloads.
Snapshot/term/peer removal clear the window and pending claims. The window never
changes quorum rules or counts sent-but-unacknowledged entries as matched.

Explicit `ReplicationWindowSettings` supports 1/2/4/8 requests and a finite byte
budget; default remains one request and 48 KiB. Admission conservatively reserves
room for one maximum 48 KiB replication batch. Existing configuration constructors
retain their default behavior. Settings are immutable once the Replica starts.
Server assembly applies the same setting to initially hosted and later joined
replicas. Benchmark-only system properties select experiments and reports record
the effective setting. No global production system-property switch is added.

### Phase 4 implementation review

The bounded peer window and explicit startup configuration are connected to
initial and dynamic replica assembly. Default remains 1. Six window tests cover
1/2/4/8, count and byte caps, immutable retry identity, later-ACK prefix retirement,
stale conflict, snapshot and epoch cleanup. Runtime 140, Replication 10 and Server
7 tests passed (157 total, zero failures/errors/skips, 2m13s). Four real three-node
128-request fixtures passed for 1/2/4/8 (33s), preserving every replica's complete
history. Native diagnostic tests passed in 23s, including both engines and storage
probe validation. No timing comparison has run.

Observers now support old and new storage submit signatures and explicitly record
memory hits. Offline reconstruction supports multiple identities, count/byte bounds
and cumulative ACK retirement; occupancy uses interval union. The initial new
multi-flight reducer test caught overlapping intervals; it was corrected and all
77 Python tests passed. The old single-flight assertions remain supported.

Architecture/pattern review: PeerReplicationWindow owns request resources and
send progress; PendingDurableAcknowledgements owns local-durability qualification;
ReplicationProgress remains confirmed quorum state. Existing factories/immutable
configuration are reused. No worker, protocol type, wire or durable format changes.
Public configuration construction remains source/binary callable through retained
constructor overloads; the new record component participates in value equality.

### Phase 5 ownership contract

Agent completion can fall through into its existing single bounded pass only when
the storage callback leaves the slot empty. It never loops completions or drains
all ingress; a callback-submitted operation remains a barrier. This changes one
scheduling turn, not Group thread ownership, spinning or queue capacity.

Inbox extraction transfers one typed `ReplicaInboxWork` to the dispatcher under
its short monitor; protocol handlers run afterward. Appends clone at most 32 KiB
before admission locking. The work owns exceptional completion until the handler
transfers it onward. Agent already serializes step and stop; Inbox.stop rejects
queued work while extracted work belongs to the executing owner. No accepted
future may be lost merely because the handler throws. Command is adopted here
for typed ownership, not a weak Object queue or a generic task bag.

### Phase 5 implementation review

Runtime regressions pass after adding callback-outside-lock, concurrent admission,
queued-versus-extracted shutdown ownership, exception completion and bounded
same-turn continuation checks. The first run failed the snapshot cancellation
rejection fixture because cleanup was now submitted in the completion turn before
the fixture shut down its executor. Injection now shuts down after actual I/O but
before its owner continuation; all failure/resource assertions remain. Final run:
143 Runtime tests, zero failures/errors/skips, 2m02s. This is an intentional
scheduling change verified at the operation boundary, not a removed assertion.

Architecture review: no new mutable Agent fields, loops, worker or admission
capacity. Typed extracted commands own terminal callback failure behavior;
protocol algorithms remain in their existing flows. Stop/step serialization
remains in Agent. Performance and cross-Group impact still require the matched
experiment and full integration gate.

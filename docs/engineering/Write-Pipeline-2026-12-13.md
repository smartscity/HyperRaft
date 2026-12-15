# Bounded write pipeline and shared publication

## Decision before implementation

Start at `679fd74`. The [journal study](Write-Publication-2026-12-13.md)
observed independent commits, small successors and admission waiting behind
a busy storage slot. Compare the ordinary journal, ordered journal, proposed
pipeline and JRaft in the same short workload. Keep the default unchanged.
The pipeline requires both `hyperraft.experimental.orderedWrites=true`
and `hyperraft.experimental.writePipeline=true` and an adapter supporting
the existing prefix sampling port. Use the journal option on fresh logs
for the comparison. No file, wire, SPI or quorum rule changes.

The pre-change structural screen covered 677 tracked production Java files.
No screened infrastructure imports were found in Core or Consensus. Review
the large existing owners before extending them.

| Priority and audit categories | Ownership and action |
| --- | --- |
| P0 B G K M | Preserve current-term quorum, peer identity and durable local bounds. A failure or reentrant stop settles all reservations. Shared publication cannot extend commitment to new entries. |
| P1 A D E N O | Keep the dispatcher and protocol as orchestrators. Compose a bounded publication from immutable batches. Keep a single worker operation and one lookahead reservation. |
| P1 C F H L | Own configuration at assembly. Keep continuity checks in the session and admission arbitration in the inbox. No infrastructure dependency in consensus. |
| P2 I J P | Keep per-logical-batch markers and physical force counters separate. Use the existing storage capability and shared executors. |

## Pattern opportunities

| Problem | Pattern decision |
| --- | --- |
| Assembly and alternatives | Use the existing assembler and a write scheduling policy. The legacy and ordered paths retain their existing contracts. No new public Builder, Abstract Factory or Facade. |
| Admission and publication | A Composite of at most two immutable command batches owns ordered local completion, release and failure. The dispatcher uses the existing admission specification and bounded storage state. |
| Protocol checks | Value objects retain immutable ranges and claims. The existing peer window and session arbitrate credits and acknowledgements. An independent State hierarchy or handler chain would duplicate those checks. |
| I/O and diagnostics | Keep the existing Storage adapter, Server decorator and observers. A separate queue, worker or storage template has no new lifetime to manage. |

## Proposed ordering

* Retain the existing 32-entry and 48 KiB limits **per logical batch and
  data RPC**. The explicit experiment permits one physical publication of
  up to two ordinary batches, at most 64 records and 96 KiB. No artificial
  waiting. Use only an already eligible adjacent batch. Each command retains
  its result slot. The shared journal force creates no business transaction.
* During monotone storage work the dispatcher can reserve one already full
  current-term successor against the known end of the immutable predecessor.
  Never expose tentative indices as locally durable. Dispatch this successor
  only after successful predecessor publication. Control work, snapshot,
  cold-read and peer priority prevent taking new speculative work.
* If the preceding quorum decision is already known, let a ready successor
  publish that older prefix. Check the ordinary ACK and completion paths.
  Never wait for more client traffic to publish a qualified commit. No
  successor means a standalone durable commit. A late ACK is rechecked.
* Two independent RPCs may refer to one locally submitted publication.
  Derive the second prefix from the immutable first batch only on a contiguous
  peer window with credit. Keep both IDs, retries, current-term checks and
  committed bounds. Only a validated same-term claim can supersede an
  earlier claim, and only the durable local prefix can be promoted.
* A follower may consume a second already queued head only for consecutive,
  pure current-term data from the same Leader with distinct identities and a
  matching first prefix. Preserve per-request commit caps. Keep all other
  cases on the ordinary path. One worker operation publishes both. Acknowledge
  each ID and its own range only after success. No waiting or skipping ahead.
* Stop closes admission and drains accepted I/O. Fail a reserved successor
  on any predecessor failure. No extra worker, cross-replica force, durability
  relaxation or reuse of sent indices.

## Acceptance

Test receipt and byte-credit lifetime, term loss, failure, overload,
reordered and early replies, no successor, zero wait, physical force count,
and follower fallback. Recheck real restart and catch-up, clean build,
gate inventory and driver tests. Use two directions and two histories with
64 outstanding transfers, 32 entries per RPC and two data RPCs per peer.
Inspect actual requests, CPU, force counts and diagnostic positions. Require
mean and P99 parity on both histories before claiming a win. The stretch
goal also requires at most half JRaft's mean with no P99 regression.

## First trial and revised scheduling decision

The first candidate (`2600c74838a2`) admitted partial adjacent batches.
The 128-request diagnostic showed two ranges ending at 16 and 33 in one
physical append. While both peer windows were still full, the next local
append through 65 started without a matching send. Later, consecutive
singletons through 66 and 67 shared disk but required separate replication
and commit progress. The empty-history timing regressed. Discard that
scheduling policy and retain the evidence.

For the next trial, take a second logical batch only if both batches are
full. Keep one unconfirmed publication in progress while a peer actually
has the durable tail in flight. After successful collection, allow a bounded
opportunity for an ACK to qualify the previous prefix before launching
the next local write. The full successor may already bind, yet no second
storage owner can start. This is an intentional scheduling tradeoff. It
adds up to 64 ms after local completion, capped at one heartbeat interval,
only when the quorum is unresolved. No coalescing sleep, extra clock thread,
or wait for a future client request. Control work, a noneligible head,
cold work, expiry, or a successful qualifying response ends the opportunity.
Do not restart the deadline for duplicate responses. Always publish a
qualified commit independently if a successor is unavailable. Verify
timeout, queue priority and no-traffic progress explicitly.

## Decision from the measurements

The [rejected first trial](../benchmark/analysis/2026-12-13-pipeline-first/final-report.en.md)
([中文](../benchmark/analysis/2026-12-13-pipeline-first/final-report.zh-CN.md))
shares no quantitative control with the
[revised comparison](../benchmark/analysis/2026-12-13-write-pipeline/final-report.en.md)
([中文](../benchmark/analysis/2026-12-13-write-pipeline/final-report.zh-CN.md)).
Compare variants only within each run. The shared host had variable load.
The first trial used only empty history. The revised candidate compared
both histories with the same production, build and driver fingerprint
`10461e3a9b5b`. Keep both write options and the journal disabled by default.

| Two rounds, 2,048 timed transfers per variant and history | Ordered v2 | Revised pipeline |
| --- | ---: | ---: |
| Empty history, Leader standalone commit forces | 60 | 18 |
| Preloaded, Leader standalone commit forces | 53 | 21 |
| Empty history, Leader data forces | 87 | 66 |
| Preloaded, Leader data forces | 77 | 64 |
| Empty history, mean append queue residence in ms | 74.835 | 3.186 |
| Preloaded, mean append queue residence in ms | 39.548 | 1.880 |

The queue timer stops at extraction. An earlier binding can move waiting
to the interval before the first peer send. The separate 128-request trace
had five local data publications. Three prior commits shared later appends,
and two were independent. The trace does not establish that the two-batch
fast path alone explains any gain. Ordinary v2 retained higher pooled
throughput on empty history. The pipeline had lower pooled means than
JRaft in both histories but missed preloaded P99. Only two of four matched
rounds met mean and P99 parity. No round met the half-mean target.

In preloaded round one the slowest eleven pipeline requests fell within
positions 66–78 of the 1,024 issued writes. The exact contribution of
scheduling, sync latency, garbage collection or peer traffic is unknown.
Keep all samples. The next investigation needs request-aligned traces
across the preload boundary and the follower commit-only path. Additional
follower metadata forces were observed in the timed window. Their cause
cannot be assigned to heartbeats from counter deltas alone.

## Architecture and design pattern review

* `ReplicaStorage` selects the write policy at assembly and retains one
  pending operation. Its immutable submitted end belongs to that operation.
  `PublicationCredit` owns a monotonic deadline with no additional thread.
  It is scoped to the dispatcher. The bound limits the explicit pacing step,
  not scheduling delay or the duration of outstanding disk I/O. The tracking
  window can include a learner or a delayed send. Neither can create a vote.
* `LeaderPublication` and `FollowerAppendBatch` compose at most two requests.
  `PublicationBatchPolicy` centralizes shared count, continuity, term and
  byte checks. Peer windows own correlation, with one maximum early claim
  per peer. Storage, vote, Apply and client result ownership are unchanged.
  Stop settles all receipts. It does not order failure callbacks globally.
* Fault injection first exposed a second exception during terminal
  diagnostics, then an earlier read tick obscured the original failure.
  `ReplicaDiagnostics` uses its last published positions at shutdown and
  `ReplicaStorage` collects fatal completions before reading the log.
  `FileLogStorage` retains the cause of the failed mutation. The failed
  follower sends neither ACK. A later reopen determines durable progress.
* A configuration change, conflict, snapshot and a higher term keep their
  ordinary paths. Storage and wire versions, public APIs, mailbox capacity
  and per-peer request limits remain unchanged. No new worker, transport
  dependency in Core, blocking dispatcher wait or unbounded queue.

## Final verification

The Java 21 clean build completed in 40 min 39 s with 99 tasks executed.
Of 906 JUnit entries, 902 passed and four diagnostic entries were skipped
by the default task. The separately enabled diagnostic suite passed all
six cases. All 203 integration tests and 92 Python tests passed. The
[gate inventory](../testing/gate-results.md) matched all 131 active and
22 architecture gates with zero missing tests.

* `LeaderWritePipelineTest` controls executor handoff, publication, ACK
  order, saturation, timeout, higher term, rejection and stop. It also
  checks single-window catch-up and two independent requests sharing one
  successful data force.
* `LeaderReplicationContinuationTest` checks identity, window bounds,
  delayed confirmation, retry and leadership epoch loss.
* `FollowerAppendBatchTest` checks commit caps, separate replies, fallback,
  stop, failure and reopen. `JournalLayoutTest` checks the retained cause.
* `JournalRecoveryAcceptanceTest` verifies Leader replacement, catch-up and
  offline replay with and without the pipeline. `NormalMatrixTest` also
  exercises the v1 adapter with the optional pipeline enabled.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=1 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

The short timing runs cover embedded submission through committed Leader
Apply in a shared JVM. Remote client RPCs, sustained checkpoint cost,
dedicated hardware, multi-machine performance and physical power loss
remain unverified. There is no migration, release or rollout.

# Bounded Leader lookahead and commit sharing

## Scope and audit before implementation

Start at `0fb9972`. Keep the [previous combination](Write-Tuning-2026-12-13.md)
as the same-build control with its original seven options. Use explicit
startup settings for the new experiments. Preserve the default, the
existing prefix storage port and the current success and restart contracts.

The structural screen covered 684 tracked production Java files. It
found no screened infrastructure imports in Core or Consensus. The
existing ReplicaInbox and LeaderReplicationFlow each have 426 lines.
Keep new reservation state and idle policy outside these owners.

| Priority and categories | Risk and scope |
| --- | --- |
| P0 B G K M | A second reservation must have a single owner, a matching term, a contiguous range and bounded credits. Preserve the single worker operation and the dispatcher quorum check. No grant based on an offer or an unforced suffix. Stop, rejection and failed persistence must settle every receipt. |
| P1 A D E N O | Move staged range ownership to a bounded publication. Compose the existing two logical batches. Do not introduce a queue of storage operations or new lifecycle flags. Preserve peer and control priority before every transfer. |
| P1 C F H L | Select policies at assembly and keep error typing, window capacity and native transport independent of the new choices. No new public API, peer message, on-disk record or migration. |
| P2 I J P | Retain independent reservation and handoff markers. Use existing metrics and the external fixed-work driver. Keep diagnostic and production state separate. |

## Pattern opportunities

| Problem | Pattern | Decision and reason |
| --- | --- | --- |
| Ownership while the worker is busy | Composite and Value Object | A dispatcher-owned reservation holds at most one immutable LeaderPublication with at most two logical batches. Each original receipt and byte credit remains identifiable. |
| Eligible batch selection | Policy Object and Specification | Reuse the mailbox seal, admission checks and control arbitration. Extend only a full first reservation with a full successor. A qualified prefix can instead use any already due first batch. |
| Durable handoff | Pipeline and Command | Reuse one serialized storage command. During an existing tail commit, enable early peer offers against the already durable tail. During an append, hold both reservations until the preceding range is durable. |
| Commit after a commit | Strategy | Reuse the ready-successor decision when intervening ACKs qualify a further advance. Never retain the earlier publication's receipt callback in a later commit. A qualified index is never held for future arrivals. |
| Dispatcher and Apply scheduling | Observer and Strategy | Reuse the completion signal, shared workers and bounded mailboxes. Keep idle policy local to each scheduler. |
| Composition and compatibility | Factory and Adapter | Reuse ReplicaAssembler, the prefix storage port and existing queue adapters. An additional Builder, public Facade, Abstract Factory, role State hierarchy, handler chain or tracing Decorator would duplicate existing owners. |

## Evidence behind the choices

In the prior [128-request probe](../benchmark/analysis/2026-12-13-adaptive-ack/final-report.en.md)
the Leader reserved entries 55–86 during the independent commit of 54.
Peer sends followed its completion. A later independent commit of 118
preceded the last 11 entries. Full-batch reservation alone cannot help
that isolated tail. The previous probe averaged 53.936 ms from submission
to local I/O and 6.094 ms from commit durability to application start.
Recompute both intervals per request. Earlier reservation can shift a
wait into the next interval. The short timing runs must decide whether
there is an end-to-end benefit.

## Validation plan

Exercise queued, partial and byte-limited batches, early and reordered
ACKs, commit rechecks, saturation, controls, executor rejection, failed
I/O, stop and replay. Run three-server typed client replacement and
offline recovery, both storage adapters, the clean Java 21 build,
diagnostics, Python checks and gates. Run one bounded comparison per
history, with fixed control, JRaft 1.4.1, write changes and combined
settings, then reverse their order and keep all observations. No automatic
repeat. Treat the requested performance goals as hypotheses.

## Architecture and design pattern review

* `LeaderReservations` owns the held Composite, immutable first offer
  plan and byte-credit transfer, replacing the single staged field on
  `LeaderAppendFlow`. Eligibility, current-term quorum, scheduler order
  and durable progress retain their existing owners. At most two batches
  await local handoff beyond the active operation. An offer plan references
  one bounded set of peer requests and is detached on handoff or stop.
* `LeaderReplicationFlow` still owns peer sends. A late second batch
  uses the same exact request identity, term, contiguous range and
  available capacity checks as an immediately paired send. A detached
  or full window forces the ordinary catch-up path. Queued higher-term
  work bars another reservation. The earlier owned publication is settled
  before the next ordinary inbox turn.
* The mailbox reuses its due-time policy. A standalone write commit can
  hand a newly qualified prefix to a due successor at completion without
  capturing the preceding publication's callback. The worker still accepts
  only an already qualified durable prefix. Failure cannot grant Apply.
* The scheduler policies are local to the [replica dispatcher](Replica-Idle-2026-12-13.md)
  and the [State stripe](Apply-Wakeup-2026-12-13.md). The idle check
  distinguishes a pending Follower append from other barriers and
  retains fatal I/O failure handling. The default dispatch loop also
  iterates the immutable roster by index. This change is common to the
  comparison arms and cannot be isolated by the switches.
* The new policies reuse the existing assembly and ports. No new
  mutable state in consensus, additional storage executor, lifecycle
  state machine, protocol type or public contract. The additional
  methods in the replication flow perform the same offer validation
  and per-peer continuation without duplicating quorum logic.

## Correctness checks

`LeaderLookaheadTest` drives the actual file worker manually. It holds
the predecessor across separate arrivals, tests one and two peer slots,
reorders early successes and injects term changes, rejection, shutdown
and a journal size failure. The commit-during-commit case records one
data publication, one separate commit and another data publication. The
last persists the older qualified prefix without committing its new tail.
The short-carrier control with sharing off still performs an independent
metadata force. Changing the property after assembly has no effect.

`NormalMatrixTest.wideLookaheadPreservesEveryReceiptAcrossThreeReplicas`
uses 384 writes and reaches 128 outstanding requests on three real servers.
It verifies every receipt and replica history. The timing workload stays
at 64 outstanding. Its traces alone may never contain two simultaneously
reserved full successors. The deterministic worker tests establish the
mechanism separately from the throughput measurements.

`JournalRecoveryAcceptanceTest` exercises a real typed client, Leader
replacement, rejoining the former Leader and offline replay with the new
options. This is a restart check. Physical power loss remains untested.

### Ordering the Apply failure checks

The next clean run exposed a race in `ApplyPipelineIntegrationTest`.
Its Leader can publish `APPLY_FAILED` for log index 4 before the test
submits its last append. `LeaderWriteAdmission` then correctly rejects
a request which the test assumes has already been admitted. The same
ordering is possible when the failing node leads Group A in the isolation
test. Use the fixture's existing latch to pause the callback until the
intended suffix has a local receipt. Release it in a `finally` block.
Require the original commit and Apply positions, the typed rejection of
the next append without any log growth and progress of Group B after
the failure. These checks change only the timing of fault injection.

### Benchmark listener lifecycle

In the first clean build the wide test failed before the first request.
Aeron reported `Address already in use` on loopback UDP port 57272.
The harness selected ephemeral sockets one at a time and closed them
before any server started. The conflicting owner is unknown. Match the
integration harness by reserving listener sockets outside the usual
ephemeral range for publications. One closeable, fleet-scoped owner holds
the three or five sockets through driver setup and server construction.
Release each only immediately before starting its server and close all
remaining leases on failure. This narrows the bind race. The Aeron API
still needs a separate bind. No retries of measured cases or data-path
changes are involved.

## Short comparison

The [report](../benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md)
and [Chinese edition](../benchmark/analysis/2026-12-13-write-lookahead/final-report.zh-CN.md)
compare the following startup selections on the same build. See the
[configuration](../03-Configuration/02-Cluster-And-Node.md) for prerequisites.

| Arm | Scope |
| --- | --- |
| P | V2 journal, ordered writes, pipeline, adaptive ACK, efficient dispatch, Follower coalescing and the original batch policy. This reuses the settings of `0fb9972` on the current binary. |
| J | SOFAJRaft 1.4.1 with the same effective two-request data window per peer. Actual occupancy is unknown. |
| M | P with `multiReserve` and `commitSharing`. A due batch can carry a qualified commit even below the original partial-fill threshold. |
| T | M with `replicaIdle` and `applyWakeup`. |

The fixed-work driver submits embedded account transfers in one Group
with three local replicas. A separate probe covers empty history only.
The local client and restart tests above exercise additional code paths
outside this measurement. No remote-client timings, capacity test,
physical fault trial or multi-host comparison are included.

### Results and decision

The measured input SHA-256 was
`ea6f624bd3538dcd24a344fd0cde4870b36fbd64f63fdb7734a3920d1126ca7a`.
Both orders used the same 60 JARs and source inputs. The runs took
291.94 s for empty history including four separate probes and 232.26 s
after preloading 4,096 transfers. All 16,384 timed receipts agreed with
the expected histories and final replicas. The 512 probe records remain
separate from the timed sample.

* T led J on throughput, mean and P99 together in two of four rounds.
  One round halved the mean with no P99 regression. T led P on all
  three in zero rounds. Neither consistent superiority nor a sustained
  twofold improvement was demonstrated.
* With empty history, T improved pooled throughput by 0.28% relative to
  P and increased P99 by 4.81%. After preload, throughput improved by
  9.53% and P99 increased by 0.16%. CPU per transfer rose in the first
  case and fell in the second. Both exceeded J. The host was busy and
  the two rounds varied considerably. These results support keeping
  all four additions experimental and disabled by default.
* Across both orders the Leader's metadata force count fell from 21
  with P to 12 with T on empty history and from 15 to 8 after preload.
  Data force counts moved from 66 to 67 and from 66 to 66 respectively.
  The deltas support reduced standalone metadata work. They cannot
  identify the individual effect of each switch or explain every tail.
* The empty-history probes did not observe early sends or a second
  reserved batch awaiting submission. The driver allows only 64
  outstanding requests, enough for two full 32-entry batches total.
  Do not attribute the throughput change to a second full reservation.
  A wider paired comparison on an isolated host with per-batch markers
  would test that mechanism. Such a timing comparison remains NOT RUN.

### Reproduction

Use Java 21 from the repository root with a fresh output directory.
Each history has a ten-minute limit. The second invocation checks the
first run's source, JARs and options. The runner never retries a case.

```sh
runner=docs/benchmark/analysis/2026-12-13-write-lookahead/evidence/empty/runner.py.txt
lib=hyperraft-benchmark/build/install/hyperraft-benchmark/lib
out=$(mktemp -d)
sha=$(python3 -B "$runner" --fingerprint)
./gradlew --no-daemon -PincludeBenchmark=true :hyperraft-benchmark:installDist
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha" --preflight
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha"
python3 -B "$runner" "$lib" "$out/history" --built-from "$sha" \
  --history 4096 --against "$out/empty"
```

## Final verification

The first clean run stopped after the UDP conflict. The second clean
run had one failure in the Apply fixture. The corrected failure and
isolation cases passed in a targeted run. The final clean build
executed all 100 tasks in 37 min 18 s with Java 21.

* The JUnit XML records 965 entries, 961 passed, zero failures or
  errors and four skips in the default suite. The enabled diagnostic
  suite expanded those entry points to six passing cases. All 205
  integration cases and all 92 Python tests passed.
* All 17 lookahead, four dispatcher idle and six State wakeup cases
  passed. The three- and five-node listener checks exercised individual
  release, duplicate reservation and startup failure cleanup.
* The [gate inventory](../testing/gate-results.md) passed 131 active
  and 22 architecture gates with no missing or misclassified tests.
  These are checks of the covered scenarios. A protocol proof and
  physical power-loss testing remain outside their scope.
* The archived evidence reconstructed the 797 measured source inputs.
  Recalculation checked all timed rows and separate probes, both
  reports, archive checksums and diagram values. Six localized SVGs
  were rendered and inspected. Mermaid sources were checked separately
  against the values without a separate Mermaid render.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=1 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:installDist \
  :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

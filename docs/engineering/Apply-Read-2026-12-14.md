# Bounded committed reads and wider pipeline checks

## Pre-change review

Baseline `b111a0c`. The [previous study](../benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md)
left all four additions off. Its 128-request combined diagnostic spent
16.286 ms on average between durable commit and business start. Grouping
by the first durable commit covering each index, 4.549 ms preceded the
first computation in that range, 4.162 ms covered earlier business work,
and 7.575 ms fell between successive installations and computations.
These are per-request means of disjoint intervals in one diagnostic.
The gaps include probe emission and scheduling. They are not savings
estimates. The question is whether reading a committed range from memory
reduces the gaps and improves completion with diagnostics off.

A structural scan of 688 tracked production Java files found no screened
infrastructure imports in Core or Consensus. ReplicaRuntime has 433 lines
and LeaderReplicationFlow has 454. Neither should own State scheduling,
result caches or measurement counters.

| Priority and audit categories | Risk and response |
| --- | --- |
| P0 B G K M | ApplyGroup owns the exact committed order, failure position and per-turn budget. Stop on the first failure. No new admission, completion or quorum decision. |
| P1 A D E N O | Storage owns the bounded recent cache and poisoned-owner checks. A cursor lives only during one drain. Avoid a second log or persistent per-Group payload queue. |
| P1 C F H L | Reuse LogStorage, entry identities and existing status and failure types. Add an optional memory-only read with a default miss. No obligatory adapter change or public configuration key. |
| P2 I J P | Use existing diagnostic spans, fixed-work validation and settings evidence without new protocol metrics. |

## Pattern opportunities

| Problem | Candidate | Adopt | Reason |
| --- | --- | --- | --- |
| Read selection | Strategy and Factory | Yes | Choose once per Group. Preserve single reads by default. |
| Cached range | Iterator and Adapter | Yes | Keep storage health checks with the file owner and hide cache internals. Delegate through the existing observation Decorator. |
| Ordered execution | Command and Pipeline | Reuse | CommittedApply already coalesces notifications on a shared worker. Reuse the same per-entry callback and failure path. |
| Eligibility and bounds | Policy Object and Specification | Reuse | One contiguous committed range, at most 32 entries and the remaining drain budget. Existing immutable LogEntry values retain payload ownership. |
| Lifecycle and notification | State, Composite and Observer | Reuse | Existing Group status, roster and signals suffice. No additional wait, thread or listener. |
| Construction | Builder, Abstract Factory, Facade and handler chain | No | No public construction or protocol dispatch change and no new component family. |

## Storage and thread boundary

`hyperraft.experimental.applyBatchRead` defaults to false. An empty
range iterator preserves the old one-at-a-time read. The existing
`entries` method can issue cold I/O for later entries and fail before
the first good entry is applied. The replication view can include
uncommitted data and assumes serialization against leadership changes.
Neither supplies the needed optional contract.

Add a default method on the storage port, with a miss for existing
adapters. The built-in file adapter checks the retained committed
boundary, captures only a complete hit from the immutable recent cache,
validates the publication again and checks health and retention while
consuming. It must never hold a cache lock across application code.
A cold or partial miss leaves the existing entry read in charge, including
corruption and absent-entry failures. Snapshots, queries and Apply stay
serialized on the State stripe. No batch survives its drain. Neither
payload mutation, speculative decode nor shared business success is allowed.

## Checks before adoption

Exercise missing and failing storage, poisoned owners, newer commitments,
metadata transitions, budget exhaustion, stop, application failure,
non-data entries, typed receipts and replay. Keep the existing CPU and
pipeline work independent. Change the local fixed-work driver limit from
128 to the existing 256 pending credits on each engine. A callback can
finish after the target poll and before the driver notices its terminal
result. If the previous outstanding count plus refill could exceed 256,
poll the target again before refilling. Do this for both engines without
changing the adapters. Preserve every terminal row, actual rejection and
deadline. Keep historical stage settings at 64 unless explicitly widened.

Measure the previous eleven options as a same-build control. Isolate
the three additions, compare the combination with JRaft, and check the
wider workloads separately. Bound each short run and preserve failures.
Require a stable throughput and tail improvement before changing defaults.
No formal capacity or remote comparisons are included.

## Architecture and design pattern review

* `CommittedLogReader.select` returns a per-Group reader factory. The
  stateless single-entry reader is reusable. The cached Strategy owns a
  cursor and range end for one turn. `ApplyGroup` adds one final factory
  reference and keeps progress updates, eligibility and failure handling.
  The worker checks the published commit and expected index for each entry.
  There is no new queue, worker or alternate State lifecycle.
* The [storage port](../05-Code-Level-Design/05-Storage/01-Log.md#optional-committed-cache-cursor)
  gains one additive default method. FileLogStorage wraps immutable hits
  with an Iterator that checks the owner again on consumption. No lock is
  held across a callback. The observation Decorator forwards this capability.
  An adapter inheriting the default cannot return an unverified range.
  Existing wire, segment, journal and business API contracts are unchanged.
* [Peer encoding reuse](Peer-Fanout-2026-12-14.md) scopes the encoding
  Strategy to one send loop. [Paired acknowledgements](Paired-Acks-2026-12-14.md)
  reuse publication ownership and existing request matching. No new mutable
  protocol state machine, worker, shared payload or consensus branch is
  required. A second queue, another role hierarchy or a general cache would
  increase the number of owners without addressing a measured wait.

## December 15 measurements

The [English comparison](../benchmark/analysis/2026-12-15-write-ablation/final-report.en.md)
and [Chinese report](../benchmark/analysis/2026-12-15-write-ablation/final-report.zh-CN.md)
retain all rounds and matched single-switch controls. Base `b111a0c`
plus the measured changes had 800 source, build and harness inputs with
SHA-256 `e94a1e095a96feb9dbb03818a3995fcedd98153dbf39bedc8161c0b3c16465d6`.
All four runs used identical sets of 60 JARs. Forward and reverse timing
orders yielded 40,960 successful transfers across 40 cases. Twelve
separate diagnostic cases yielded 3,840 traces. The recorded pending
peaks reached each requested limit. Elapsed times including warmups and
separate probes where enabled were 422.52, 368.30, 237.11 and 294.52 s.

* The combined settings led JRaft on throughput, mean and P99 together
  in two of eight paired rounds and led the control in four. Combined
  pooled P99 exceeded both controls in each workload. All three new
  settings stay off by default.
* Encoding reuse alone led the prior settings on all three measures
  in three of four rounds at width 64. It reduced allocated bytes per
  transfer in both pooled histories. CPU per transfer fell on empty history
  but rose slightly with preload. A dedicated-host reproduction of this
  one change has higher priority than adopting the combination.
* In the 128-request diagnostic with only batched reads enabled, five
  range lookups covered all 128 entries. Time from durable commit to
  business start averaged 6.456 ms against the control's 9.671 ms.
  Only 0.098 ms of the control's 4.926 ms mean cumulative inter-entry
  gaps overlapped the measured read spans. This does not attribute
  the difference to retrieval. The timed preloaded case regressed.
* Wider diagnostics show actual paired publication. At width 256 all
  three HyperRaft settings paired two logical batches in six of eleven
  data forces. The prior settings already include multiple reservations.
  The traces cannot determine which extra replies the dispatcher collected
  in a particular pass. The separate controlled tests exercise that rule.
  Extra acknowledgement handling alone raised pooled P99 at width 256.

### Reproduction

Build with JDK 21. Each comparison has a 600-second cap and no automatic
retry. Keep source and distribution fixed until all cases finish. The
control uses the prior eleven options on the same build. Default V1,
remote client performance, long runs and independent hosts remain untested
in this performance comparison.

```sh
runner=docs/benchmark/analysis/2026-12-15-write-ablation/evidence/empty/runner.py.txt
lib=hyperraft-benchmark/build/install/hyperraft-benchmark/lib
out=$(mktemp -d)
sha=$(python3 -B "$runner" --fingerprint)
./gradlew --no-daemon -PincludeBenchmark=true :hyperraft-benchmark:installDist
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha" --preflight
python3 -B "$runner" "$lib" "$out/empty" --built-from "$sha"
python3 -B "$runner" "$lib" "$out/history" --built-from "$sha" --history 4096 --against "$out/empty"
python3 -B "$runner" "$lib" "$out/wide128" --built-from "$sha" --inflight 128 --against "$out/empty"
python3 -B "$runner" "$lib" "$out/wide256" --built-from "$sha" --inflight 256 --against "$out/empty"
```

## Isolation fixture and earlier runs

The first clean build recorded five integration failures (three leadership
changes and two unknown write outcomes) and one isolation timeout. All
19 cases in the three affected classes passed unchanged on a targeted
rerun. The second clean run recorded nine process or Rebalance failures,
including test certificate generation and readiness timeouts, and the
same isolation timeout. The host was heavily loaded. Exact attribution
of the election and process failures remains unknown.

Both isolation failure stacks show the 180-second limit interrupting
fixture creation at the append of a cold Group in the 500-Group case.
The shared State worker had not yet started for that case. Prepare
independent cold Group files with four test-only bounded workers. Use
the Tools executor factory and join in the original order before
creating the one-worker coordinator. Keep all 610 real logs, every
durable append and commit, the original five-second progress checks,
and the 180-second test limit. Exercise the same backlog with fresh
coordinators for both read strategies. This fixture is outside the
measured sources. No election, client or process deadlines change.

The updated isolation test passed in 101.758 s on a targeted run.
Four of the nine process cases still encountered certificate or startup
timeouts. The same nine passed with C1 compilation and Serial GC in the
test JVMs. A full build with those options passed all 206 integration
and 281 Runtime cases. The only failure in that build was the separate
JRaft Counter listener startup with TCP `Address already in use`. The
external port owner is unknown. BenchmarkTcpPorts must release a socket
before Bolt binds it, leaving a race. No timing case was retried. Neither
of these JVM overrides was used for the account measurements.

## Final verification

The final clean run used the regular Java 21 settings without test JVM
overrides. All 100 tasks executed in 33 min 20 s. The JUnit reports
contain 989 entries with 985 passes, four skips in the default suite,
zero failures and zero errors. The separate enabled suite expanded the
skipped entry points into six passing diagnostic cases. All 206 integration
tests and all 281 runtime tests passed. The isolation test exercised both
read paths in 91.238 s. The JRaft Counter test passed on this run.

All 92 Python tests passed. The [gate inventory](../testing/gate-results.md)
passed 131 active and 22 architecture checks with no missing tests.
Offline checks recomputed all timed rows and probes from the four archived
workloads, reconstructed the source inputs, checked eight ZIP archives
and 26 checksums, and compared the report and diagram values. Ten SVGs
were rendered and inspected. The Mermaid sources were checked against
the measured values. These tests cover the exercised executions, without
proving protocol correctness or host-independent capacity.

```sh
./gradlew --offline --no-daemon --console=plain --max-workers=1 clean build \
  -PincludeBenchmark=true :hyperraft-benchmark:installDist \
  :hyperraft-benchmark:normalStageTest --continue --info
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

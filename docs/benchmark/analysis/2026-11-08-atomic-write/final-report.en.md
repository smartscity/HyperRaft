# Normal writes: stable positions 1–12 with method and operation leaves

**This is deeper diagnosis, not a production speedup.** All earlier reports remain intact. H is still slower in probe-free first writes. Deep diagnostics expose work previously grouped as waiting in positions 1, 3 and 12, and substantial observer effects.

Measured 2026-11-08 UTC in [Actions 42459935949](https://github.com/smartscity/HyperRaft/actions/runs/42459935949), source `e1c5c8b7f5d69e4fcc61cb6f75dfe3c8f4284a2a`. Subsequent report work adds offline artifacts only; production sources match full-gate source `c3dd7f1`.

## Overview: E2E first, then core positions

Each fresh JVM contains three replicas, one group, empty business history and one normal write, with no business warmup. Three trials are independent fleets, not three consecutive requests. H/J request windows are 1, batch caps 32 entries / 48 KiB, account history SHARED. JRaft 1.4.1 uses sync/syncMeta/pipeline and Disruptor capacity 4096. H uses Aeron and J native TCP, on one hosted machine/JVM. Embedded client ingress excludes client network RPC.

### Probe-free E2E: first-write behavior

| Trial | HyperRaft ms | JRaft ms |
|---:|---:|---:|
| 1 | 40.426 | 18.138 |
| 2 | 62.993 | 17.140 |
| 3 | 82.472 | 18.685 |

P99 / P99.9 / throughput capacity: N/A. Three cold first writes do not establish steady-state or tail behavior.

### Deep diagnostic E2E: localization, not uninstrumented performance

| Trial | HyperRaft ms | JRaft ms |
|---:|---:|---:|
| 1 | 132.629 | 55.851 |
| 2 | 113.812 | 52.928 |
| 3 | 103.032 | 45.354 |

Diagnostic trial 1 is 132.629 / 55.851 ms; independent probe-free trial 1 is 40.426 / 18.138 ms. These are different requests, so subtraction cannot yield exact per-stage observer cost. Deep observation clearly changes first-write behavior. All diagrams consistently show trial 1. Instrumentation can trigger transformation, loading and CPU competition; no production optimization gain is claimed.

![legend](legend.en.svg)

![overview](overview.en.svg)

![timeline](timeline.en.svg)

Icons identify participating work: disk does not mean all time is device service, and network does not mean all time is link transit. Lock/JVM evidence requires aligned events; unknown time is not colored as GC. Resource rows overlap and must not be summed.

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["1. Admission / memory and scheduling<br/>52.323 ms"]
    H9["9. Accepted to commit dispatch<br/>16.720 ms"]
    H12["12. Commit dispatch to business Apply<br/>8.737 ms"]
    H3["3. Business computation<br/>39.345 ms"]
    H4["4. State installation<br/>0.053 ms"]
    H5["5. Result delivery / observation<br/>15.451 ms"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["1. Admission / memory and scheduling<br/>6.652 ms"]
    J9["9. Accepted to commit dispatch<br/>17.122 ms"]
    J12["12. Commit dispatch to business Apply<br/>3.259 ms"]
    J3["3. Business computation<br/>21.917 ms"]
    J4["4. State installation<br/>2.418 ms"]
    J5["5. Result delivery / observation<br/>4.483 ms"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
```

**Stable numbering:** E2E = 1 → 9 → 12 → 3 → 4 → 5; 2 = 9 + 12; 9 includes 8 while 6/7 are potentially parallel storage views; 12 includes 10/11.

## Detail: all twelve parent positions

Self wall subtracts observed child methods from an invocation; it is not pure CPU and may include unobserved calls, loading, waits and observer cost. Cross-thread spans are projected onto the named thread, not proof that all its work determines the critical path. Columns decompose independently; equal child IDs do not guarantee matched boundaries. Charts show the six largest leaves; the [complete leaf index](leaf-index.en.md) and [complete call table](complete-calls.tsv) retain all methods and inclusive/self/CPU values. Unobserved residue stays UNKNOWN. Native/syscall and instruction-level decomposition is not complete.

### 1. Admission

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 1 | 52.323 | 6.652 | +45.671 / +686.57% |

A request enters the queue, is extracted, then creates its handler, passes checks and reserves indexes. H's four intervals are 6.925, 3.334, 1.487 and 40.578 ms. The largest interval is after extraction. Even the 1.487 ms queue interval includes publication and extraction operations.

The new observation identifies `ReplicaInbox.appendWork`: 38.557 ms self wall, overlapping 38.148 ms of same-thread loading of `ReplicaInboxWork$Appends`. Creating the first handler triggers class loading, and that class is an explicit Byte Buddy instrumentation target. **This locates class loading in this diagnostic; ordinary loading, transformation and scheduling shares remain unknown.** Index reservation itself accounts for 1.113 ms self wall.

J spends 6.088 ms before the publication-return boundary and 0.564 ms after it, ending at the log-manager entry. J uses Disruptor plus separate log/disk queues; this H version already has pre-admission and autonomous storage consumption. J avoids this H-specific handler load, but its position 1 ends earlier, so the full gap is not evidence of a queue-architecture disadvantage.

Next compare empty-business runs with and without preloading diagnostic target classes, alongside probe-free controls. Test whether the 38 ms moves before issuance; this first tests measurement effects, not production speed. Historical T1 wakeup, T3 combination and T6 lock experiments apply only to their original sustained-load cases. None was rerun or globally ruled out here.

![1](leaves-1.en.svg)

### 2. Accepted to business Apply

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 2 | 25.457 | 20.381 | +5.076 / +24.90% |

This is position 9 plus position 12: acceptance until account computation starts. It is an enclosing span, not extra work. H is 25.457 ms and J 20.381 ms. H is slightly faster in position 9 in trial 1; the excess is mainly in position 12.

Inspect preparation, replication, commit persistence, business decoding and handoff separately. Require both the enclosing span and E2E to improve; moving cost between positions is not a gain. This run changes diagnostics only. Earlier reports remain intact and are not subtracted across runners.

### 3. Business computation

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 3 | 39.345 | 21.917 | +17.428 / +79.52% |

This span includes more than the account algorithm. Of H's 39.345 ms, the account entry contributes 35.567 ms self wall, overlapping 34.865 ms of same-thread `AccountComputation` loading. Once inside `prepare`, self wall is 3.772 ms. J has 15.651 ms entry self wall, 15.328 ms overlapping class loading and 6.190 ms `prepare` self wall.

It would be wrong to say H's account algorithm performs 17 ms more work. In trial 1, the larger excess precedes entry into the computation method and coincides with first class loading. Deep instrumentation can amplify this in both engines. Other H replicas also show class-loader monitor waits; their parallel time must not be added to the leader's latency.

First isolate class loading / observer initialization, then compare `prepare` allocations and CPU on identical inputs. Pre-initialization and allocation reduction remain NOT RUN. Preserve business semantics and label warmed measurements separately from cold writes.

![3](leaves-3.en.svg)

### 4. State installation

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 4 | 0.053 | 2.418 | -2.365 / -97.82% |

Both install the same account model, receipts and outbox history. Trial 1 is 0.053 ms for H and 2.418 ms for J; this is not an H disadvantage in this sample. Leaves include installation, the shared-history policy, and receipt/event updates. J's entry and receipt additions are larger, but a different replica may initialize shared classes first, so this does not prove a universally superior memory implementation.

Retain the current path first. If repeated isolation confirms excess cost, reduce unnecessary copies while verifying identical history and bounds. No new optimization ran; SHARED history is already enabled on both sides.

![4](leaves-4.en.svg)

### 5. Result delivery / observation

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 5 | 15.451 | 4.483 | +10.969 / +244.70% |

After state installation, the caller must observe completion. H's 15.451 ms consists of 0.051 ms to the apply marker and 15.400 ms to observed result. The latter includes 8.824 ms aggregate `poll` self wall and about 6.280 ms across result codec methods. The poll figure sums repeated completion checks and retrieval, not one continuous sleep.

J's 4.483 ms uses a state-machine callback and also contains result codecs. This is a difference in the current benchmark adapters, not proof that all HyperRaft clients require polling. Independently test notifications versus polling and direct result delivery versus codecs, preserving receipts, errors and leadership-change ownership. These changes are NOT RUN; codec removal must preserve matched contracts.

![5](leaves-5.en.svg)

### 6. Log task preparation and queue

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 6 | 6.434 | 3.361 | +3.073 / +91.43% |

Despite the queue label, this interval starts at acceptance and includes task construction before storage begins. H is 6.434 ms and J 3.361 ms. Projected onto H's owner thread, replication registration is 2.387 ms, remaining preparation 2.044 ms and append-task construction 1.172 ms. J mainly spends 3.087 ms in log-manager indexing, memory registration and disk publication.

These are method wall times on the named thread. The consumer may start while the producer's enqueue call is still returning, so that call is not all consumer queue wait. Actual enqueue entry/return boundaries are listed separately below. Optimize construction, cold initialization or signaling only after correlating these boundaries. Pre-admission and autonomous consumption already exist; the old single-slot explanation does not describe this code. No new scheduling experiment ran.

![6](leaves-6.en.svg)

| Actual boundary | H ms |
|---|---:|
| Acceptance to actual enqueue entry | 5.618 |
| Enqueue entry to return or I/O start, whichever is earlier | 0.816 |
| Enqueue return to I/O start | 0.000 |

Enqueue return overlaps I/O: True

### 7. Leader log persistence

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 7 | 4.346 | 1.727 | +2.620 / +151.73% |

H's log persistence span is 4.346 ms: 1.706 ms of force-call self wall, 1.493 ms of remaining file open/replace/close work, and 0.806 ms of remaining segment work. Existing probes separately label data, metadata and directory force below. Probe boundaries differ slightly; their difference is not disk cost.

J's 1.727 ms includes 1.070 ms in RocksDB write and 0.549 ms building WriteBatch. RocksDB native internals are not decomposed into physical writes and fsyncs; this does not prove one disk write. H persists both logs and metadata, involving more file operations. Measured calls explain local costs, not an exclusive device-level cross-engine cause.

Independently test metadata coalescing, reduced object/file preparation and syscall-level subdivision while retaining acknowledged-write recovery. Removing force was not tested and is not an immediately adoptable optimization.

![7](leaves-7.en.svg)

| force | H ms |
|---|---:|
| FORCE_DATA | 0.658 |
| FORCE_DIRECTORY | 0.263 |
| FORCE_METADATA | 0.793 |

### 8. First send to ACK

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 8 | 9.351 | 8.869 | +0.482 / +5.44% |

Trial 1 is 9.351 ms for H and 8.869 ms for J. H's ACK-linked follower path is: send-to-receive 2.432, receive-to-storage 0.439, persistence 4.235, persistence-to-ACK 0.228, and return-to-leader-consumption 2.017 ms. Within follower persistence, force calls contribute 1.972 ms self wall and remaining file replacement work 1.215 ms.

The network icon denotes transport participation. The 2.432 / 2.017 ms spans also contain message processing and scheduling, not pure NIC/link time. Both J follower storage paths are observed, but the ACK is not uniquely associated with a peer. Selecting the faster follower would fabricate J's critical path; its network subsegments remain UNKNOWN.

Independently test H response enqueue/consumption and file operations. J needs RPC identity plus receive and ACK-send boundaries. Transport and disk changes are NOT RUN. All trials remain visible; the first sample's small gap is not a steady-state network conclusion.

![8](leaves-8.en.svg)

| Engine / follower | Storage call ms (parallel, not additive) |
|---|---:|
| HYPERRAFT node-2 | 4.235 |
| HYPERRAFT node-3 | 4.598 |
| JRAFT 127.0.0.1:35291 | 1.075 |
| JRAFT 127.0.0.1:38225 | 0.726 |

### 9. Accepted to commit dispatch

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 9 | 16.720 | 17.122 | -0.402 / -2.35% |

The sequence is acceptance → first send → ACK → commit dispatch. Position 8 is the middle interval, not an additional cost. H is 7.150 / 9.351 / 0.219 ms; J is 8.199 / 8.869 / 0.054 ms. H's full position 9 is 0.402 ms lower in trial 1, so it must not be assumed to remain the largest disadvantage.

H's pre-send work largely consists of this request's replication preparation and storage-task construction. J switches to a replicator thread. The 4.965 ms not covered by admission-thread methods is not proof of idle waiting: `Replicator.sendEntries` on another thread is retained in the complete-call table. Its full call crosses the first-send boundary and cannot be added wholesale to 9.1.

Check cold initialization before reducing repeated construction or scheduling. The 0.219 ms after ACK is a possible target, but eliminating it cannot save tens of milliseconds. Proposals remain NOT RUN. A single first business write excludes an unfinished previous business request, not background protocol/JVM work.

![9](leaves-9.en.svg)

### 10. Commit preparation and queue

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 10 | 0.455 | N/A | N/A |

H spends 0.455 ms from commit-task preparation to storage start, including 0.335 ms outside observed methods. Handoff is involved, but wakeup and OS scheduling are not separately measured. J has no equivalent independent commit-position storage task: N/A, not zero. Its whole Apply queue must not be assigned to this slot.

If this grows under load, test bounded notification coalescing and consumer scheduling while retaining commit order and cross-group fairness. Historical scheduling experiments do not exclusively explain this interval; new proposals are NOT RUN.

![10](leaves-10.en.svg)

### 11. Commit position persistence

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 11 | 2.138 | N/A | N/A |

After quorum confirmation, H persists the commit position: 2.138 ms here, including 1.157 ms force-call self wall, 0.833 ms remaining file replacement and 0.116 ms write calls. J advances its in-memory commit position and dispatches to the FSM without H's separate commit-file path.

Source and trace confirm this additional serial dependency. Changing it requires reviewing coalesced persistence or recovery-derived boundaries, then validating crash recovery and acknowledged success. Do not remove persistence merely to resemble J's diagram. Changes are NOT RUN; the whole interval is not an unconditional saving.

![11](leaves-11.en.svg)

### 12. Commit dispatch to business Apply

| # | H ms | J ms | Gap / relative gap |
|---:|---:|---:|---:|
| 12 | 8.737 | 3.259 | +5.478 / +168.07% |

H's 8.737 ms comprises commit preparation/handoff 0.455, commit persistence 2.138, owner acknowledgement 0.163, and acknowledgement-to-business-computation 5.982 ms. The first two are positions 10 and 11. J totals 3.259 ms and lacks H's separate commit-file write.

Calling the final interval only Apply dispatch wait was too broad. Of H's 5.982 ms, decoding and request-field reading already account for 4.716 ms; 1.258 ms is outside observed methods. This is not 5.982 ms simply waiting for a thread. J includes about 1.383 ms codec self wall, 1.339 ms FSM progression and 0.529 ms unobserved time. Both perform actual execution preparation.

Independently test commit metadata design, decoder cold initialization and real handoff. A wakeup change should reduce the relevant handoff interval; it cannot remove decoding already executing. Candidates are NOT RUN. Retain index-ordered Apply and commit/receipt semantics.

![12](leaves-12.en.svg)

## All three diagnostic trials per position

| # | H 1 / 2 / 3 ms | J 1 / 2 / 3 ms |
|---:|---|---|
| 1 | 52.323 / 38.884 / 27.375 | 6.652 / 7.093 / 3.710 |
| 2 | 25.457 / 31.782 / 21.904 | 20.381 / 19.416 / 18.984 |
| 3 | 39.345 / 28.460 / 47.028 | 21.917 / 22.087 / 17.765 |
| 4 | 0.053 / 5.384 / 0.053 | 2.418 / 1.663 / 2.013 |
| 5 | 15.451 / 9.302 / 6.672 | 4.483 / 2.668 / 2.882 |
| 6 | 6.434 / 11.400 / 6.579 | 3.361 / 6.219 / 6.254 |
| 7 | 4.346 / 7.922 / 5.136 | 1.727 / 0.678 / 2.181 |
| 8 | 9.351 / 10.581 / 7.263 | 8.869 / 7.490 / 8.666 |
| 9 | 16.720 / 21.543 / 14.563 | 17.122 / 16.603 / 16.379 |
| 10 | 0.455 / 1.492 / 0.370 | N/A / N/A / N/A |
| 11 | 2.138 / 1.910 / 1.946 | N/A / N/A / N/A |
| 12 | 8.737 / 10.239 / 7.341 | 3.259 / 2.813 / 2.605 |

## Attribution evidence: method wall, CPU and JVM are not additive

| Engine / method | inclusive ms | self ms | CPU ms |
|---|---:|---:|---:|
| HYPERRAFT `ReplicaInbox.appendWork` | 38.557 | 38.557 | 10.493 |
| HYPERRAFT `AccountStateMachine.applyRequest` | 39.430 | 35.608 | 11.488 |
| HYPERRAFT `AccountComputation.prepare` | 3.778 | 3.772 | 0.094 |
| HYPERRAFT `ReplicaInbox.enqueueOwnedAppend` | 3.466 | 3.466 | 1.861 |
| HYPERRAFT `AccountCodec.encode` | 3.081 | 3.055 | 1.045 |
| JRAFT `AccountStateMachine.applyRequest` | 24.412 | 15.756 | 14.689 |
| JRAFT `AccountComputation.prepare` | 6.266 | 6.190 | 3.100 |
| JRAFT `JraftAccountReplica.append` | 5.411 | 3.132 | 3.267 |
| JRAFT `LogManagerImpl.appendEntries` | 3.095 | 3.087 | 1.781 |
| JRAFT `AccountCodec.encode` | 1.783 | 1.741 | 0.813 |

CPU belongs to the complete invocation, which may cross parent positions. It is not exclusive CPU for a position, and wall-minus-CPU is not automatically GC/scheduling. JVM events use a same-JVM clock offset; trial-1 offset-deviation P95 is 0.059 / 0.140 microseconds for H/J, not a global accuracy guarantee. Background compilation and idle-thread parks are not request waits.

| Trial / engine | Class | Same-thread main-path class-load overlap ms |
|---|---|---:|
| 1 / HYPERRAFT | AccountComputation | 34.865 |
| 1 / JRAFT | AccountComputation | 15.328 |
| 2 / JRAFT | AccountComputation | 18.937 |
| 2 / HYPERRAFT | AccountComputation | 21.895 |
| 3 / HYPERRAFT | AccountComputation | 38.689 |
| 3 / JRAFT | AccountComputation | 13.061 |

## Next priorities and experiment scope

1. **Control observer effects first.** Load diagnostic target classes without business writes; compare with no preload and probe-free independent controls. Test whether class loading moves out of positions 1/3 while retaining the original cold-first-write profile.
2. **Isolate adapter work in 5 / 12.** Test result notification and request/result codec initialization separately. Executing methods are not all queue waits.
3. **Review storage in 7 / 11.** File-call and independent commit-persistence costs are observed; examine syscalls and recovery semantics before coalescing. Do not remove durability.
4. **Complete cross-engine identity in 8.** Especially J ACK peer and RPC receive/send boundaries; keep unknown network intervals explicit.

All candidates are **NOT RUN**. This run adds auditable diagnostics, not production optimization. Existing pre-admission, autonomous storage and COMMIT_ONLY remain. Historical T1/T3/T6 gains/regressions are not overwritten by cold writes. Preserved reports: [single write](../2026-11-08-single-write/final-report.en.md), [autonomous storage](../2026-11-07-autonomous-storage/final-report.en.md), [overview](../2026-11-07-current-overview/final-report.en.md). Current probe-free H is 40.426–82.472 ms versus 39.235–49.213 ms previously. Different runs with unchanged production do not establish a code regression.

## Validation and reproduction

Actions freshly ran 5 Java tests (including one real three-replica fixture per engine), 130 Python tests and the distribution build: all passed, zero failures/skips. All 12 requests succeeded and all 6 diagnostic hierarchies closed. The timed matrix took 132.206 seconds without retries. Full production gates are inherited from successful run 42446672268 after source equality checks; its 785 tests were not rerun here. ZIP SHA-256, raw manifest and independent local reduction match the Actions summary.

[Evidence / validation](../../evidence/2026-11-08-atomic-write/validation.json) · [Raw manifest](../../evidence/2026-11-08-atomic-write/manifest.json) · [Receipt](../../evidence/2026-11-08-atomic-write/receipt.json) · [Full summary](single-summary.json) · [Source map](source-map.md) · [Artifact](https://github.com/smartscity/HyperRaft/actions/runs/42459935949/artifacts/13609600595)

Raw artifact: 38,681,181 bytes; SHA-256 `4eb612720af7a87d372e29c57f577405cae7b8048463ede7143429f3e36ce834`. The archive retains probes, thread IDs and raw timestamps; summaries and verification are retained locally.

```bash
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist
python3 -B scripts/benchmark/normal_single_write.py validate \
  --output <artifact>/measurement --report <new-output-directory>
python3 -B scripts/benchmark/normal_single_write.py run --atomic \
  --output <new-raw-directory> --data-root <new-data-directory> --report <new-report-directory>
```

run performs a new bounded measurement and requires clean source, Java 21 and a built distribution; validate only reduces existing data. A probe-free case can directly run `io.hyperraft.benchmark.NormalSingleWriteCase HYPERRAFT <output> <data>` using the distribution classpath; the receipt retains exact JVM arguments. This report grants no automatic repeat, merge or release.

Design and method: [diagnostic design](../../../engineering/Normal-Write-Atomic-Diagnostics-2026-11-08.md), [report contract](../../../engineering/Performance-Report-Contract.md). Benchmark-owned Observer/Interceptor state leaves production protocol state, bounds, pools, durability and receipts unchanged. Remaining limits: cold/observer effects, same-host transport, missing J ACK identity, native/syscall internals and unobserved gaps. This report does not claim exhaustive root-cause attribution.

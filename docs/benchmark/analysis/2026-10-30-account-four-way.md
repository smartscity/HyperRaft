# HyperRaft vs JRaft: account write paths and latency

This review compares the four cases measured on 2026-10-30. HyperRaft has lower
observed throughput in both modes; the current evidence identifies concrete path
differences, but does not attribute the throughput gap to an individual stage.
Architecture quality alone does not establish single-Group performance superiority.

## How to read the timing labels

- **MEASURED**: median of the two samples' latency percentiles or throughput values.
  Latency runs from embedded request submission through the load driver's observation
  of the applied result, including admission/queueing and completion polling.
- **DERIVED**: `32 / median TPS * 1000`, an effective elapsed time per completed
  32-request batch. It includes the measurement's final drain. It is not an
  instrumented batch service time, a percentile, or an extra latency to add to P50.
- **UNKNOWN**: this run did not record that stage's duration. No proportional
  allocation of end-to-end latency to individual stages is justified.
- Orange boxes identify concrete cost candidates or adapter differences; they do
  **not** establish measured bottlenecks. Both columns preserve committed-apply
  success semantics. Green boxes contain observed end-to-end measurements.

Evidence: [original report](../evidence/2026-10-30-account-four-way/remote/report/report.md),
[JSON summary](../evidence/2026-10-30-account-four-way/remote/report/summary.json),
[execution contract](../../engineering/Benchmark-Account-Four-Way-2026-10-30.md),
[Actions run](https://github.com/smartscity/HyperRaft/actions/runs/41081081446).
Measured source: `8758df27fcf23af54a9de7a1ac0c6ae0b3cf4f1b`; diagnostics were disabled.

## 1. Normal writes: left HyperRaft, right JRaft

Each request is one Raft entry. Native log/storage batching may still combine
multiple entries. Business computation occurs during committed Apply on replicas.
The diagram abstracts each engine's native replication internals.

```mermaid
flowchart LR
    subgraph HN["LEFT — HyperRaft NORMAL"]
        direction TB
        HN0["Request / one entry<br/>Queue and admission: UNKNOWN"]
        HN1["Disruptor append batching<br/>Batch wait: UNKNOWN"]
        HN2["Local segmented WAL + Aeron replication<br/>Local persistence overlaps replication<br/>Durability / replication time: UNKNOWN"]
        HN3["Durable commit-position publication<br/>Metadata file + directory force<br/>Time: UNKNOWN"]
        HN4["Committed Apply computes business result<br/>Account / receipt / outbox copies<br/>Compute + installation time: UNKNOWN"]
        HN5["Benchmark adapter polls commit/applied index<br/>Reads receipt and returns encoded result<br/>Completion overhead: UNKNOWN"]
        HN6["MEASURED: 679.629 requests/s<br/>End-to-end P50: 96.207 ms<br/>End-to-end P99: 188.219 ms"]
        HN0 --> HN1 --> HN2 --> HN3 --> HN4 --> HN5 --> HN6
    end
    subgraph JN["RIGHT — SOFA JRaft 1.4.1 NORMAL"]
        direction TB
        JN0["Request / one entry<br/>Queue and admission: UNKNOWN"]
        JN1["Node.apply / native batching<br/>Batch wait: UNKNOWN"]
        JN2["Native RocksDB + Bolt replication<br/>sync and syncMeta enabled<br/>Durability / replication time: UNKNOWN"]
        JN3["Native majority commit processing<br/>Internal persistence breakdown: UNKNOWN"]
        JN4["Committed Apply computes business result<br/>Same account / receipt / outbox copies<br/>Compute + installation time: UNKNOWN"]
        JN5["Benchmark FSM completes result Future<br/>Load driver observes completion<br/>Completion overhead: UNKNOWN"]
        JN6["MEASURED: 847.787 requests/s<br/>End-to-end P50: 63.701 ms<br/>End-to-end P99: 180.355 ms"]
        JN0 --> JN1 --> JN2 --> JN3 --> JN4 --> JN5 --> JN6
    end
    HN ~~~ JN
    classDef candidate fill:#fff1d6,stroke:#ad6500,color:#332200
    classDef measured fill:#e5f5eb,stroke:#267044,color:#133b24
    class HN2,HN3,HN5,JN5 candidate
    class HN6,JN6 measured
```

**Observed gap:** HyperRaft throughput is approximately **19.8% lower**; its
median sample P50 is **32.506 ms higher**. This P50 difference is not a measured
storage or scheduler duration. Completion plumbing differs between the adapters,
so the entire gap cannot be assigned to the consensus engines.

## 2. Precomputed writes: left HyperRaft, right JRaft

Both cases execute a ReadIndex barrier for each prepared batch and permit only
one dependent batch in flight. All measured batches contained 32 requests.
The next dependent batch waits for the previous result's application.

```mermaid
flowchart LR
    subgraph HP["LEFT — HyperRaft PRECOMPUTED"]
        direction TB
        HP0["Gather 32 business requests<br/>Admission / batch wait: UNKNOWN"]
        HP1["ReadIndex + wait for applied index<br/>Barrier time: UNKNOWN"]
        HP2["Enqueue Apply query to capture snapshot<br/>Additional queue / scheduling boundary<br/>Snapshot wait: UNKNOWN"]
        HP3["Prepare ordered COW results + encode<br/>Business computation: UNKNOWN"]
        HP4["Reserve result slot / append one result entry<br/>Disruptor + WAL + replication + commit<br/>Write-path time: UNKNOWN"]
        HP5["Apply results; wait for applied index + READY<br/>Caller polls and decodes result<br/>Apply / completion time: UNKNOWN"]
        HP6["MEASURED: 2892.004 requests/s<br/>End-to-end P50: 20.906 ms<br/>End-to-end P99: 36.569 ms<br/>DERIVED: 11.065 ms per completed batch"]
        HP0 --> HP1 --> HP2 --> HP3 --> HP4 --> HP5 --> HP6
    end
    subgraph JP["RIGHT — SOFA JRaft 1.4.1 PRECOMPUTED"]
        direction TB
        JP0["Gather 32 business requests<br/>Admission / batch wait: UNKNOWN"]
        JP1["ReadIndex + wait for applied index<br/>Barrier time: UNKNOWN"]
        JP2["Read immutable snapshot directly<br/>No separate Apply query in this adapter<br/>Snapshot access: UNKNOWN"]
        JP3["Same ordered COW preparation + encoding<br/>Business computation: UNKNOWN"]
        JP4["Append one result Task<br/>Native RocksDB + Bolt + commit<br/>Write-path time: UNKNOWN"]
        JP5["Apply results and complete Future in FSM<br/>Caller polls and distributes results<br/>Apply / completion time: UNKNOWN"]
        JP6["MEASURED: 4518.205 requests/s<br/>End-to-end P50: 11.665 ms<br/>End-to-end P99: 72.614 ms<br/>DERIVED: 7.082 ms per completed batch"]
        JP0 --> JP1 --> JP2 --> JP3 --> JP4 --> JP5 --> JP6
    end
    HP ~~~ JP
    classDef candidate fill:#fff1d6,stroke:#ad6500,color:#332200
    classDef measured fill:#e5f5eb,stroke:#267044,color:#133b24
    class HP2,JP2,HP4,HP5,JP5 candidate
    class HP6,JP6 measured
```

**Observed gap:** HyperRaft throughput is approximately **36.0% lower**; its
median sample P50 is **9.241 ms higher**. Effective elapsed time per completed
batch differs by approximately **3.983 ms**, derived from throughput, not stage
instrumentation. The lower observed HyperRaft P99 is also real in these samples,
but two short samples cannot establish a tail-latency guarantee.

The shared driver requests a `0.1 ms` park per loop. This is a configured wait,
not a measured sleep duration or total polling cost. HyperRaft's lane advances
one asynchronous state transition per poll; additional transitions can expose
more scheduling waits. Their contribution to the gap remains UNKNOWN.

## 3. Storage cost: confirmed operations, unknown duration

| Boundary | HyperRaft implementation | JRaft comparison case |
|---|---|---|
| Log append | Open segment channel, write batch, force data, close channel | Native RocksDB; sync enabled |
| Publish appended last index | Force temporary metadata file, atomic rename, force directory | Native internal handling; equivalent operation count not audited here |
| Publish advanced commit index | Replace metadata again, with file force and directory force | Native internal handling; equivalent operation count not audited here |
| Time spent in these operations | **UNKNOWN for this run** | **UNKNOWN for this run** |

For a same-segment append followed by one separate commit-position update,
HyperRaft's code path contains **five force calls**: one data force and two
file/directory pairs. This is not five calls per business request, does not count
the entire cluster, and is not a measured runtime count. Batch aggregation,
commit advancement and segment lifecycle affect the actual count.

Disruptor amortizes admission/append work; it does not remove these durable
publication operations. Local persistence and replication already overlap in
the current Leader append path. Any optimization must retain durability and
committed-apply success semantics; this review proposes no persistence redesign.

## 4. What the result does and does not explain

| Issue | Confirmed evidence | Consequence / missing measurement |
|---|---|---|
| Durable publication cost | HyperRaft has the file/rename/directory sequence above | First candidate to measure: force count, duration and storage queue wait |
| Preparation scheduling | HyperRaft queries the Apply owner; this JRaft adapter reads an immutable snapshot directly | Attribute snapshot queue wait separately before judging the whole engine |
| Completion plumbing | HyperRaft NORMAL polls indices and reads receipts; JRaft completes a Future in its FSM | Shared success semantics do not mean identical adapter overhead |
| Business batching | NORMAL has one request per entry; PRECOMPUTED has 32 | The 4.26x / 5.33x gains include batching, not just computation placement |
| Growing example state | Each installation copies accumulated receipts and outbox | Costs grow during each sample; faster cases also reach larger histories |
| Architecture coverage | One Group, three replicas in one JVM, two logical CPUs | Does not establish multi-Group scalability or isolation advantages |
| Native implementations | Aeron/segmented WAL vs Bolt/RocksDB | This is a full-strategy comparison, not an isolated transport or storage test |

Priority for a follow-up is to measure durable I/O, ReadIndex wait, snapshot queue
wait, Apply, and result delivery independently, and to control state-history cost
and completion boundaries. Do not add stage percentiles together: stage P50/P99
values generally do not sum to end-to-end P50/P99. Use correlated request/batch
timelines when locating the critical path.

The original run used separate 5-second warmup fleets followed by fresh 10-second
measurement fleets, forward/reverse case order, and 64 outstanding requests.
All eight samples passed the recorded correctness checks. This remains
**HOSTED_QUICK_OBSERVATION_COMPLETE**, formal comparison **NOT_COMPARABLE**.
No new Benchmark, profiling run or fault/soak run was performed for this review.

## Source map

Paths refer to the implementations used by this comparison; this document is
an evidence review, not a replacement for the owning design specifications.

- [HyperRaft normal completion adapter](../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftAccountTarget.java)
- [HyperRaft precomputed lane](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/precompute/PrecomputedLane.java)
- [JRaft precomputed lane](../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountLane.java)
- [JRaft FSM completion](../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java)
- [Shared load driver](../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/AccountBenchmark.java)
- [Shared account state installation](../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java)
- [Log batch and commit publication](../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Segment append](../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java)
- [Atomic metadata replacement](../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java)
- [Leader disk/replication overlap](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java)

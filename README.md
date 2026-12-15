# HyperRaft

**Raft correctness, Aeron transport, and a runtime designed for predictable latency
across many independent groups.**

HyperRaft is an embeddable Java framework for replicated, stateful applications.
It draws on SOFAJRaft's experience with practical Raft systems and uses Aeron for
transport, with its own consensus, persistence, and execution runtime.

The goal is to let applications such as account services and matching systems
keep business state close to execution while gaining replication, recovery, and
operational control. Each group has its own ordered history and state machine;
applications can distribute independent groups across nodes as they grow.

**Local write comparison, December 15, 2026.** On the experimental V2
pipeline with peer fan-out, enabling compact encoding, lean polling and
commit carry together trailed SOFA JRaft 1.4.1 on P99 and process CPU per
write in all eight paired rounds. Keep the options off by default.

At 64 outstanding transfers after 4,096 earlier writes, commit carry alone
reached 617 transfers/s against JRaft's 456. P99 was 183 vs 189 ms and
process CPU per write was 45% higher. With empty history it reached
357 vs 392 transfers/s. The short runs used one Group and three local
replicas in one JVM on a shared host. Default storage remains v1.
See the [current comparison](docs/benchmark/analysis/2026-12-15-replication-cost/final-report.en.md),
[中文报告](docs/benchmark/analysis/2026-12-15-replication-cost/final-report.zh-CN.md),
[previous comparison](docs/benchmark/analysis/2026-12-15-write-ablation/final-report.en.md),
[上一轮报告](docs/benchmark/analysis/2026-12-15-write-ablation/final-report.zh-CN.md),
[lookahead study](docs/benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md),
[此前预留与唤醒报告](docs/benchmark/analysis/2026-12-13-write-lookahead/final-report.zh-CN.md),
[previous scheduling study](docs/benchmark/analysis/2026-12-13-adaptive-ack/final-report.en.md),
[earlier pipeline](docs/benchmark/analysis/2026-12-13-write-pipeline/final-report.en.md)
and [v1 comparison](docs/benchmark/analysis/2026-12-13-publication-journal/final-report.en.md).

## Why HyperRaft

A fast network is only one part of a fast replicated application. A request also
passes through admission, scheduling, encoding, durable storage, quorum
coordination, and state-machine execution. Queues, disk stalls, allocations, and
thread contention at any of these stages can dominate tail latency.

HyperRaft focuses on that complete path: reduce unnecessary work, share execution
resources across groups, batch work within explicit limits, and keep overload
visible. Every optimization must preserve the distinction between a message
accepted by transport, a log entry durably stored, a command committed by Raft,
and a result applied to business state.

## What we learn from JRaft

[SOFAJRaft](https://github.com/sofastack/sofa-jraft) demonstrates how an embeddable
Java Raft implementation can support multiple groups, replication pipelines,
linearizable reads, recovery, and cluster operations. Its
[user guide](https://www.sofastack.tech/en/projects/sofa-jraft/jraft-user-guide/)
also makes batching, in-flight limits, and state-machine execution explicit
performance concerns.

| Strength we draw on | How it shapes HyperRaft |
| --- | --- |
| Practical election and failover behavior | Use pre-vote and explicit term, vote, and quorum rules; exercise leader loss, rejoin, and minority isolation. |
| Batching and replication pipelines | Amortize work across bounded replication and apply batches. Keep progress, ordering, and durability explicit; further pipelining requires correctness and performance validation. |
| ReadIndex for linearizable reads | Establish a quorum-confirmed read barrier and wait for local application to reach it. Batch compatible read requests while retaining their deadlines. |
| Snapshots, learners, membership changes, and leadership transfer | Treat recovery and operational changes as part of the framework's core responsibilities. |
| Cluster-oriented failure tests | Test observable client results and state-machine histories through real clusters, including partitions, restarts, and catch-up. |
| Metrics with Raft meaning | Measure replication lag, apply progress, batch sizes, and ReadIndex outcomes alongside transport activity. |

JRaft is an engineering reference. HyperRaft validates its own implementation
against Raft invariants and its own acceptance tests. The
[pinned reference inventory](docs/testing/reference-sources.md) records the
upstream scenarios used in that work.

## What we take from Aeron

Aeron provides a transport model with explicit control over sending, polling, and
flow control. Its [publication API](https://aeron.io/docs/aeron/publications-subscriptions/)
accepts data into a local log buffer without blocking for network delivery; the
[Media Driver](https://aeron.io/docs/aeron/media-driver/) handles the transport work.

| Aeron strength | How HyperRaft uses the idea |
| --- | --- |
| Asynchronous publication and subscription | Separate message transport from Raft state transitions and application execution. |
| Explicit backpressure and offer results | Bound pending sends, retry within a deadline, and surface failure when work cannot proceed. |
| Controlled polling and agent duty cycles | Make receive budgets and execution ownership explicit so transport callbacks remain small. |
| Buffer-oriented messaging | Use binary messages with explicit buffer lifetimes; pursue fewer copies and allocations where ownership permits. |
| Driver counters and stream diagnostics | Use transport evidence to distinguish network pressure from replication, storage, or apply delays. |

A positive Aeron offer means local transport acceptance. HyperRaft still owns
quorum commitment, durable storage, recovery, and client completion. It uses Aeron
Transport; its Raft runtime and storage are implemented independently of Aeron
Cluster and Aeron Archive.

Aeron's [Java programming guide](https://github.com/aeron-io/aeron/wiki/Java-Programming-Guide)
provides the polling and buffer contracts behind these choices. Reducing copies
remains an optimization direction governed by buffer ownership and application
semantics.

## Where HyperRaft focuses its optimization

### Share workers across groups

Independent Raft groups should have independent protocol state without requiring
an independent thread pool for each group. HyperRaft uses shared managed workers
and bounded mailboxes, and serializes each group's state-machine work through
shared execution stripes.

This design aims to reduce thread proliferation, scheduling overhead, and idle
resource cost as group counts grow. Work budgets and admission limits matter
because busy groups still compete for shared CPU and storage.

### Batch work within a latency budget

Replication batches, state-work mailboxes, and ReadIndex batches amortize repeated
coordination and processing. Batch sizes and outstanding work remain bounded so
throughput improvements do not depend on accumulating an ever-growing backlog.

The optimization target is useful throughput at a controlled tail latency. Batch
size, scheduling frequency, and read deadlines must be evaluated together.

### Reduce storage write amplification

The current segmented log appends records to active segments. Advancing the
commit index updates small metadata rather than rewriting historical payloads.
Primitive offset and term indexes support lookup without retaining every log
payload in memory, and recovery scans records incrementally.

Blocking log I/O runs on shared storage workers. Durable completion still follows
the required data and metadata force operations before replication progress is
acknowledged. The [storage design](docs/05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)
defines those guarantees.

The [experimental journal](docs/engineering/Write-Publication-2026-12-13.md)
combines records and their durable bounds in one force per ordinary append
batch. It periodically copies a bounded suffix into the segmented log.
Existing directories stay on their original storage path.

### Make overload predictable

Admission limits, bounded queues, and explicit timeout and rejection paths make
resource exhaustion visible to callers. Accepted work needs a defined completion
or failure path, including during shutdown.

This is essential for latency: adding an unbounded queue can preserve apparent
acceptance throughput while making actual response times unusable. A client write
whose response is lost also needs an explicit unknown outcome; blindly retrying
it can repeat a business effect.

### Keep the hot path small

Protocol state has explicit owners. Storage and state-machine execution have
separate execution responsibilities. Binary encoding and bounded handoffs keep
the work at each boundary understandable and open to measurement.

Further reductions in allocation, copying, wakeups, and contention are performance
work to validate against the full request path. Their value depends on message
size, durability requirements, group count, and workload.

### Keep observation affordable

Typed metric handles are bound during assembly, keeping metric registration and
label construction out of event recording. Node aggregates and a bounded group
metric tier control time-series growth; detailed peer and stream state belongs in
on-demand diagnostics.

The aim is to explain where latency comes from without adding blocking observation
work to consensus. The [JRaft and Aeron reference analysis](docs/observability/01-JRaft-Aeron-Reference-Analysis.md)
explains the measurement choices and their limits.

## The end goal

**A production-ready foundation for latency-sensitive stateful services, combining
Raft's consistency guarantees with efficient transport and economical execution
across many groups.**

That goal has several concrete dimensions:

| Dimension | Target outcome |
| --- | --- |
| Correctness | Durable acknowledged writes, ordered committed execution, and linearizable reads under the documented failure model. |
| Latency | Predictable p99 and p99.9 response times at sustained load, with queueing, storage, network, and apply costs measured separately. |
| Throughput | Efficient batching and resource use while preserving the same durability and consistency semantics. |
| Scale | More independently placed groups per node with controlled growth in threads, memory, file descriptors, and metric series. |
| Resilience | Recover from crashes, replace failed leaders, catch up lagging replicas, and change membership safely when the required quorum is available. |
| Operability | Explain slow requests and unhealthy groups, and perform leadership transfer, rebalance, and node drain through controlled operations. |
| Application experience | Let applications define deterministic business state and behavior while the framework owns replication and recovery mechanics. |

Performance comparisons must use equivalent durability and consistency settings,
with hardware, payloads, group counts, load, and latency distributions disclosed.
For [normal account writes](docs/engineering/Write-Path-Correctness-2026-12-13.md#performance-acceptance),
the first target is mean and P99 latency at or below JRaft for both empty and
preloaded histories. The next target halves JRaft's mean while keeping P99
at or below JRaft's. Production capacity remains unverified.

## Current stage

**Single-cluster, three-zone placement.** [Configure selected groups](docs/03-Configuration/13-Topology-And-Protection.md)
to keep one voter in each of three zones during placement and governed
rebalancing. Two healthy, connected voters retain a majority after one
zone fails. The operator supplies the physical inventory.

Maven Central publication is being prepared under `com.smartscity`. The prepared
`0.1.0` version targets tag `v0.1.0` and is **not yet a published Maven Central
release**. The coordinates below refer to the configured client/server modules; `RELEASE_VERSION` is a
placeholder that must be replaced only after a version is publicly available.

```xml
<dependency>
  <groupId>com.smartscity</groupId>
  <artifactId>hyperraft-client</artifactId>
  <version>RELEASE_VERSION</version>
</dependency>
```

```kotlin
implementation("com.smartscity:hyperraft-client:RELEASE_VERSION")
implementation("com.smartscity:hyperraft-server:RELEASE_VERSION")
// Spring Boot applications may use hyperraft-spring-boot-starter instead.
```

Java 21 is required. See the [publication module plan and release procedure](docs/RELEASE.md)
for the complete coordinates, protected staging workflow and manual Central
Publish step. HyperRaft is licensed under [Apache-2.0](LICENSE).

HyperRaft is under active development; `0.1.0` is the initial publication
candidate. Multi-group execution,
Aeron transport, segmented persistence, snapshots, ReadIndex, membership operations,
and observability have implementations and acceptance coverage. Coverage and
operational readiness still have gaps; the end goal above is a development target.

Direct typed business results and configurable Record/SBE application codecs
are implemented. The current [architecture review](docs/engineering/v1.0-Architecture-Review.md)
and [acceptance closeout](docs/engineering/v1.0-Acceptance-2026-10-17.md) describe
the combined mainline baseline. Architecture Freeze and release approval remain
separate decisions. The subsequent [Control/MGT completion](docs/engineering/Control-MGT-Acceptance-2026-10-17.md)
adds sampled inventory summaries, server-side queries, bounded operation timelines,
and Server diagnostic/metric views. Service publishing remains manual; Group
bootstrap and cross-Cluster ownership migration require separate reviewed contracts.

The [test gates](docs/testing/README.md) and
[observability acceptance status](docs/observability/07-Acceptance-Status.md)
record evidence and open work. Normal builds exclude the
[Benchmark platform](docs/engineering/Benchmark-Platform.md).
The [JRaft comparison guide](docs/benchmark/JRAFT-COMPARISON.md) separates
the local embedded smoke run from the full paired comparison and multi-host
capacity tests. Both broader evaluations remain outstanding.

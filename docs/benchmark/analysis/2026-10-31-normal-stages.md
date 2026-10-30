# Ordinary writes: where the request time goes

**COMPARISON ACCEPTANCE: REJECTED — native diagnostic interference.**
The timings below are complete observations from the first instrumented run, but
JRaft emitted thousands of signal-triggered diagnostic writes during recording.
They must not be used to rank normal engine performance. The stage-only recorder
has been corrected; a clean timed replacement is still NOT_RUN.

The measured path is **NORMAL only**: command submission, native batching and
consensus, business computation during Apply, state installation, and observed
completion. Both engines ran twice, in H/J/J/H order, on the same Actions runner.

[Actions run 41092901383](https://github.com/smartscity/HyperRaft/actions/runs/41092901383)
completed successfully on source `ca19cd63c0e2c16910346c9262c17f23836c8ec1`.
All **11,338 HyperRaft** and **7,596 JRaft** successful requests have complete
correlated stage boundaries. This is an instrumented hosted diagnostic;
`formalComparison=NOT_COMPARABLE`, `baselineEstablished=false`.

## Read the comparison

**Left: HyperRaft. Right: JRaft. Every value is milliseconds.**
Orange bars indicate the higher mean in that row, blue the lower mean, and all
bars use one scale. A small bar still has its exact numerical label. Green headers
show the entire submission-to-observed-result latency, not a final-stage duration.

![Observed positions; comparison rejected because of diagnostic interference](../evidence/2026-10-31-normal-stages/remote/stage-comparison-reviewed.svg)

The first five rows partition the request. Rows 6–12 expose internal intervals
already included above; they overlap and must not be added to the first five.
Each position includes mean, P50 and P99. The [generated report](../evidence/2026-10-31-normal-stages/remote/report.md)
contains the complete numerical table and precise native boundaries.

## Main flow with the large interval opened up

This flow splits “accepted to business Apply” into **accepted to commit dispatch**
and **commit dispatch to business Apply**. The six means along each column add to
that column's total, subject to displayed rounding. Percentiles do not add.

```mermaid
flowchart LR
    subgraph H["HyperRaft — WHOLE REQUEST mean 113.000 ms"]
        direction TB
        H1["1. Submission / admission<br/>mean 2.789 ms"]
        H2["2a. Accepted → commit dispatch<br/>mean 27.442 ms"]
        H3["2b. Commit dispatch → business Apply<br/>mean 81.692 ms · 72.3% of total"]
        H4["3. Business computation<br/>mean 0.013 ms"]
        H5["4. Immutable state installation<br/>mean 0.641 ms"]
        H6["5. Applied result → observed completion<br/>mean 0.423 ms"]
        H1 --> H2 --> H3 --> H4 --> H5 --> H6
    end
    subgraph J["JRaft — WHOLE REQUEST mean 165.140 ms"]
        direction TB
        J1["1. Submission / admission<br/>mean 5.173 ms"]
        J2["2a. Accepted → commit dispatch<br/>mean 42.455 ms"]
        J3["2b. Commit dispatch → business Apply<br/>mean 103.876 ms · 62.9% of total"]
        J4["3. Business computation<br/>mean 0.245 ms"]
        J5["4. Immutable state installation<br/>mean 1.504 ms"]
        J6["5. Applied result → observed completion<br/>mean 11.887 ms"]
        J1 --> J2 --> J3 --> J4 --> J5 --> J6
    end
    H ~~~ J
    classDef lower fill:#e7f1fb,stroke:#377eb8,color:#172b4d
    classDef higher fill:#fff1df,stroke:#d98220,color:#172b4d
    class H1,H2,H3,H4,H5,H6 lower
    class J1,J2,J3,J4,J5,J6 higher
```

## What the measurements establish

All statements in this section describe the contaminated recording only. They
locate elapsed intervals, not a clean comparison or a sole causal explanation.

1. **The largest interval in both paths is commit dispatch to business Apply.**
   HyperRaft spends a mean 81.692 ms there; JRaft spends 103.876 ms. This includes
   backlog from earlier requests, scheduling, reads and decoding. HyperRaft also
   includes its commit-metadata storage work here. It is not the CPU cost of
   computing this request, nor a direct measurement of pure queue wait.
2. **HyperRaft's extra commit publication is measured, but it is not the entire
   large interval.** Its commit-storage queue is 0.248 ms and metadata persistence
   is 1.729 ms on average, nested inside the 81.692 ms interval. JRaft has no
   corresponding independent committed-index file publication in this path;
   the right-hand cells are N/A, not zero.
3. **Native storage and replication are visible separately.** Leader synchronous
   log persistence averages 3.001 / 6.585 ms; first-send-to-first-successful-ACK
   averages 10.270 / 39.219 ms. The latter includes follower processing/storage and
   callback scheduling, not just network latency. Storage and replication can
   overlap, so their means are not a serial end-to-end sum.
4. **Completion observation has a visible asymmetry.** After state installation,
   the means are 0.423 / 11.887 ms. The native completion adapters and polling
   differ, and the whole-request measurement includes that cost.
5. **This run does not reproduce the previous performance ordering.** HyperRaft's
   mean total is lower in this instrumented run: 113.000 versus 165.140 ms.
   Therefore it cannot support the claim that HyperRaft is universally slower,
   or that an architectural advantage guarantees higher throughput. The previous
   uninstrumented four-way measurements remain a different experiment.

JRaft's large tail is visible in multiple intervals: for example, storage P50 is
1.247 ms but P99 is 197.500 ms; completion-observation P50 is 0.599 ms but P99 is
370.735 ms. The account computation P50 is approximately 0.004 ms in both engines.
These are elapsed intervals, so GC, descheduling and instrumentation can inflate
them. Identifying which cause dominates requires a separate causal experiment;
the current report does not label every long interval as an algorithmic cost.

## Conditions and evidence

The raw recordings contain **3,359 / 3,289** JRaft FileWrite events attributed to
`SIGUSR2 handler`, versus zero in both HyperRaft recordings. Their timestamps span
the measured windows, and retained node/thread-pool dump files confirm ongoing
diagnostic work. FileWrite duration sums overlap across handler threads and must
not be treated as wall-clock pause time or added to request latency. See
[recording observations](../evidence/2026-10-31-normal-stages/remote/recording-observations.json).

The [JRaft user guide](https://www.sofastack.tech/projects/sofa-jraft/jraft-user-guide/)
documents SIGUSR2 diagnostic dumps. The pinned 1.4.1 binary registers that handler
in NodeImpl initialization. The experiment's general JFR profile also enabled
asynchronous sampling. Their interaction is the working mechanism to eliminate;
an isolated before/after timing experiment has not established its exact latency
contribution. Changing output directories alone did not remove the interference.
This mechanism is consistent with OpenJDK 21's
[JFR sampler using a suspended-thread task](https://github.com/openjdk/jdk21u/blob/master/src/hotspot/share/jfr/periodic/sampling/jfrThreadSampler.cpp)
and [POSIX suspend/resume defaulting to SIGUSR2](https://github.com/openjdk/jdk21u/blob/master/src/hotspot/os/posix/signals_posix.cpp).

The correction uses an explicit stage-event recording without the profile preset,
keeps native consensus/storage untouched, and rejects exports with asynchronous
sampling events or signal-handler activity. Original CI artifacts remain immutable;
their generated `COMPLETE` status means trace completeness, not accepted performance.

- Hosted runner: 2 logical CPUs, AMD EPYC 9V74, approximately 8 GB RAM, ext4,
  Temurin Java 21.0.13; 1 GiB Java heap. Hardware and binary hashes are retained.
- Three replicas share one JVM and host; one Group, 64 inflight requests, one
  request per log entry, identical transfer operation and committed-Apply success
  contract. Client RPC is excluded. Native storage and transport implementations
  differ intentionally.
- Each sample uses a separate 5 s warmup fleet and fresh 10 s measurement fleet.
  HyperRaft samples: 6,028 and 5,310 requests. JRaft: 3,643 and 3,953 requests.
- The opt-in JFR recording and pinned-JRaft interception introduce overhead.
  Recording the same logical boundaries does not imply equal instrumentation cost.
  Shared-host scheduling and JVM pauses remain part of observed latency.
- Immutable receipt/outbox copies grow with completed history. Because equal
  measurement durations produce different history lengths, these observations
  are not a controlled fixed-state microbenchmark or formal capacity comparison.
- Both actual-replica fixed-operation fixtures passed, with 128/128 correlated
  requests each. All timed cases passed history and replica-agreement checks.
  No timed retry followed this successful matrix.

The [retained report and statistics](../evidence/2026-10-31-normal-stages/remote/report.md),
[run receipt](../evidence/2026-10-31-normal-stages/remote/validation.json), and
original raw artifact preserve provenance. Raw JFR, exported events, per-request
stages, environment, process results and source/binary hashes are inside `raw.zip`.
The initial preparation-only failure is retained separately; it launched no timed
case. See the [owning design and validation record](../../engineering/Benchmark-Normal-Stages-2026-10-31.md).

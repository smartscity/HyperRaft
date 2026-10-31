# Ordinary writes: corrected stage benchmark

**COMPLETE — bounded hosted diagnostic; not a formal capacity baseline.**

This run fixes the recorder, not the HyperRaft write algorithm. The previous contaminated report is preserved.

Measured source: `d301fd779fdf8e6f6a351de2ec889f8811866240`. [GitHub Actions 41167409525](https://github.com/smartscity/HyperRaft/actions/runs/41167409525)

[Raw evidence and validation](../../evidence/2026-10-31-normal-stages/corrected-41167409525/validation.json) · [Preserved old report (rejected comparison)](../2026-10-31-normal-stages.md)

## Whole request

| Engine | Complete requests | Mean / P50 / P99 |
|---|---:|---|
| HYPERRAFT | 11100/11100 | mean 115.705 / P50 100.792 / P99 347.334 ms |
| JRAFT | 18079/18079 | mean 70.676 / P50 61.321 / P99 382.872 ms |

Observed lower mean: **JRAFT**. Observed lower P99: **HYPERRAFT**.

In this run, HyperRaft/JRaft mean latency ratio is 1.637. This is an observation under the conditions below, not an architectural or production-capacity ranking.

## Where the mean difference appears

| Additive interval | HyperRaft minus JRaft (ms) |
|---|---:|
| Submission / admission queue | +2.772 |
| Accepted to commit dispatch | +11.302 |
| Commit dispatch to business Apply | +31.189 |
| Business computation | +0.001 |
| Immutable state installation | -0.205 |
| Applied result to observed completion | -0.029 |
| **Whole request** | **+45.029** |

Positive means HyperRaft takes longer. This locates elapsed-time differences; it does not prove their cause. Commit-dispatch-to-Apply includes queues, reads/decoding, scheduling, and HyperRaft commit storage. It must not be relabeled as pure disk, network, or GC time. P99 is a separate comparison from the mean.

## Resource flow: left HyperRaft, right JRaft

![Resources and stage durations](resource-flow.en.svg)

Blue: network; orange: disk; green: heap; teal: CPU; gray: queues; purple: P99 and possible cross-stage jitter.

ACK spans include follower disk and scheduling. Disk spans include software/locks. Heap-copy spans include CPU and allocation. These are overlapping resource roles, not exclusive network/disk/RAM service times. A high P99 is not proof of GC.

## Additive main flow

Means along one column add to total mean. P50/P99 never add. Nested storage/replication spans must not be added again.

```mermaid
flowchart LR
    subgraph H["HYPERRAFT — WHOLE REQUEST: mean 115.705 / P50 100.792 / P99 347.334 ms"]
        direction TB
        H1["1. Submission / admission queue<br/>mean 3.171 / P50 1.164 / P99 46.468 ms"]
        H2["2. Accepted to commit dispatch<br/>mean 31.783 / P50 22.665 / P99 130.583 ms"]
        H3["3. Commit dispatch to business Apply<br/>mean 79.688 / P50 69.512 / P99 283.789 ms"]
        H4["4. Business computation<br/>mean 0.013 / P50 0.004 / P99 0.220 ms"]
        H5["5. Immutable state installation<br/>mean 0.640 / P50 0.370 / P99 3.132 ms"]
        H6["6. Applied result to observed completion<br/>mean 0.410 / P50 0.170 / P99 2.752 ms"]
        H1 --> H2 --> H3 --> H4 --> H5 --> H6
    end
    subgraph J["JRAFT — WHOLE REQUEST: mean 70.676 / P50 61.321 / P99 382.872 ms"]
        direction TB
        J1["1. Submission / admission queue<br/>mean 0.399 / P50 0.082 / P99 3.995 ms"]
        J2["2. Accepted to commit dispatch<br/>mean 20.481 / P50 2.867 / P99 368.664 ms"]
        J3["3. Commit dispatch to business Apply<br/>mean 48.499 / P50 45.139 / P99 116.069 ms"]
        J4["4. Business computation<br/>mean 0.012 / P50 0.002 / P99 0.035 ms"]
        J5["5. Immutable state installation<br/>mean 0.845 / P50 0.420 / P99 3.898 ms"]
        J6["6. Applied result to observed completion<br/>mean 0.439 / P50 0.141 / P99 3.388 ms"]
        J1 --> J2 --> J3 --> J4 --> J5 --> J6
    end
    H ~~~ J
```

## All 12 measured positions

![Paired stage chart](stage-comparison.en.svg)

| Position | HyperRaft mean / P50 / P99 | JRaft mean / P50 / P99 |
|---|---|---|
| 1. Submission / admission queue | mean 3.171 / P50 1.164 / P99 46.468 ms | mean 0.399 / P50 0.082 / P99 3.995 ms |
| 2. Accepted to business Apply | mean 111.471 / P50 97.353 / P99 337.169 ms | mean 68.980 / P50 59.766 / P99 381.906 ms |
| 3. Business computation | mean 0.013 / P50 0.004 / P99 0.220 ms | mean 0.012 / P50 0.002 / P99 0.035 ms |
| 4. Immutable state installation | mean 0.640 / P50 0.370 / P99 3.132 ms | mean 0.845 / P50 0.420 / P99 3.898 ms |
| 5. Applied result to observed completion | mean 0.410 / P50 0.170 / P99 2.752 ms | mean 0.439 / P50 0.141 / P99 3.388 ms |
| 6. Storage setup / queue (overlap detail) | mean 0.225 / P50 0.080 / P99 2.203 ms | mean 15.619 / P50 0.190 / P99 277.663 ms |
| 7. Leader synchronous log persistence (overlap detail) | mean 2.610 / P50 1.446 / P99 20.805 ms | mean 2.580 / P50 0.581 / P99 47.023 ms |
| 8. First send to first successful ACK (overlap detail) | mean 10.640 / P50 8.053 / P99 74.862 ms | mean 18.783 / P50 2.599 / P99 278.166 ms |
| 9. Accepted to commit dispatch (overlap detail) | mean 31.783 / P50 22.665 / P99 130.583 ms | mean 20.481 / P50 2.867 / P99 368.664 ms |
| 10. Commit storage queue (overlap detail) | mean 0.229 / P50 0.069 / P99 1.891 ms | N/A: no separate commit-index file |
| 11. Commit metadata persistence (overlap detail) | mean 1.942 / P50 1.115 / P99 24.338 ms | N/A: no separate commit-index file |
| 12. Commit dispatch to business Apply (overlap detail) | mean 79.688 / P50 69.512 / P99 283.789 ms | mean 48.499 / P50 45.139 / P99 116.069 ms |

## Measurement boundaries

1. **Submission / admission queue**: Submission to HyperRaft index reservation or JRaft LogManager entry; includes upstream admission/batching.
2. **Accepted to business Apply**: Acceptance to business computation start: the parent consensus/Apply interval.
3. **Business computation**: Shared account computation elapsed time; not exclusive CPU time.
4. **Immutable state installation**: Immutable state installation includes heap allocation and cumulative receipt/outbox copies.
5. **Applied result to observed completion**: Installation to driver-observed completion includes result handling, native progress and polling.
6. **Storage setup / queue**: Acceptance to synchronous storage invocation, including setup/locks and queueing.
7. **Leader synchronous log persistence**: Full synchronous append method, not pure device latency; batch latency is attributed to every covered request.
8. **First send to first successful ACK**: First send to first successful covering ACK includes transport, follower persistence and callback scheduling. Pure wire time is not isolated.
9. **Accepted to commit dispatch**: HyperRaft COMMIT_SUBMITTED versus JRaft FSMCaller.onCommitted entry: native handoff boundaries, not identical commit algorithms.
10. **Commit storage queue**: HyperRaft commit-storage queue. JRaft has no equivalent independent committed-index file publication on this path.
11. **Commit metadata persistence**: HyperRaft commit-metadata persistence; nested inside commit-dispatch-to-Apply. N/A is not zero consensus cost.
12. **Commit dispatch to business Apply**: Commit dispatch to business computation includes scheduling/read/decode; HyperRaft additionally includes commit storage work.

## Conditions and interpretation limits

- H/J/J/H order; each case has a separate 5 s warmup fleet and a fresh 10 s measured fleet.
- Three replicas in one JVM on a hosted runner; one Group, 64 inflight, one request per entry. Client RPC is excluded.
- Native durability and committed Leader Apply remain required. Acknowledged histories and replica agreement must pass.
- Stage-only JFR v2 excludes the asynchronous profile. No sampled events, signal-handler events or nonempty native dumps may pass the gate.
- The driver parks for a requested 0.1 ms per poll; real scheduling delays are included in observed latency.
- Receipt/outbox copies grow with history. Equal-duration samples complete different request counts and are not fixed-state microbenchmarks.
- JVM/OS jitter, locks and recorder overhead can stretch any stage. Per-request causal attribution is NOT_MEASURED.
- formalComparison=NOT_COMPARABLE; baselineEstablished=false. Do not compare the old contaminated timing as a performance gain.

## Individual samples

| Order | Engine | Requests | TPS | Mean latency ms |
|---:|---|---:|---:|---:|
| 1 | HYPERRAFT | 5747 | 569.075 | 111.484 |
| 2 | JRAFT | 9163 | 907.971 | 69.784 |
| 3 | JRAFT | 8916 | 887.782 | 71.592 |
| 4 | HYPERRAFT | 5353 | 529.955 | 120.237 |

Environment fingerprint: `Linux 7.0.0-1017-azure/AMD EPYC 9V74 80-Core Processor/2/8317923328/21.0.13+9-LTS/ext4`.

The Chinese and English reports and figures use the same summary and identical numerical values.

# Normal account writes: measured stage comparison

**COMPLETE — instrumented hosted diagnostic, not a formal capacity baseline.**

![Paired stage durations](stage-comparison.svg)

All numbers are measured durations in milliseconds. Green headers cover the **entire request**.
Main-path means add to total mean for the same requests. P50/P99 do not add.
Detailed intervals overlap the main path and each other; do not sum them.

Source: `ca19cd63c0e2c16910346c9262c17f23836c8ec1`. Order: HyperRaft / JRaft / JRaft / HyperRaft.
Each case: separate 5 s warmup, fresh 10 s measured fleet, 3 replicas / 1 JVM / 1 Group / 64 inflight.
One request per log entry. Native durability and Leader Apply remain required. Client RPC is excluded.

| Engine | Complete request coverage | Whole-request latency |
|---|---:|---|
| HYPERRAFT | 11338/11338 | mean 113.000 / P50 100.413 / P99 496.806 ms |
| JRAFT | 7596/7596 | mean 165.140 / P50 113.655 / P99 913.844 ms |

## Additive flow: left HyperRaft, right JRaft

```mermaid
flowchart LR
    subgraph H["HYPERRAFT — WHOLE REQUEST: mean 113.000 / P50 100.413 / P99 496.806 ms"]
        direction TB
        H1["1. Submission / admission queue<br/>mean 2.789 / P50 1.243 / P99 21.443 ms"]
        H2["2. Accepted to business Apply<br/>mean 109.134 / P50 97.632 / P99 452.612 ms"]
        H3["3. Business computation<br/>mean 0.013 / P50 0.004 / P99 0.250 ms"]
        H4["4. Immutable state installation<br/>mean 0.641 / P50 0.331 / P99 3.443 ms"]
        H5["5. Applied result to observed completion<br/>mean 0.423 / P50 0.164 / P99 3.199 ms"]
        H1 --> H2 --> H3 --> H4 --> H5
    end
    subgraph J["JRAFT — WHOLE REQUEST: mean 165.140 / P50 113.655 / P99 913.844 ms"]
        direction TB
        J1["1. Submission / admission queue<br/>mean 5.173 / P50 0.590 / P99 142.027 ms"]
        J2["2. Accepted to business Apply<br/>mean 146.330 / P50 107.548 / P99 782.683 ms"]
        J3["3. Business computation<br/>mean 0.245 / P50 0.004 / P99 0.611 ms"]
        J4["4. Immutable state installation<br/>mean 1.504 / P50 0.156 / P99 26.227 ms"]
        J5["5. Applied result to observed completion<br/>mean 11.887 / P50 0.599 / P99 370.735 ms"]
        J1 --> J2 --> J3 --> J4 --> J5
    end
    H ~~~ J
```

## Per-position comparison

Distributions pool the two samples per engine; these are not medians of sample percentiles.

| Position | HyperRaft mean / P50 / P99 ms | JRaft mean / P50 / P99 ms | Mean comparison |
|---|---|---|---|
| 1. Submission / admission queue | mean 2.789 / P50 1.243 / P99 21.443 ms | mean 5.173 / P50 0.590 / P99 142.027 ms | H/J = 0.54x |
| 2. Accepted to business Apply | mean 109.134 / P50 97.632 / P99 452.612 ms | mean 146.330 / P50 107.548 / P99 782.683 ms | H/J = 0.75x |
| 3. Business computation | mean 0.013 / P50 0.004 / P99 0.250 ms | mean 0.245 / P50 0.004 / P99 0.611 ms | H/J = 0.05x |
| 4. Immutable state installation | mean 0.641 / P50 0.331 / P99 3.443 ms | mean 1.504 / P50 0.156 / P99 26.227 ms | H/J = 0.43x |
| 5. Applied result to observed completion | mean 0.423 / P50 0.164 / P99 3.199 ms | mean 11.887 / P50 0.599 / P99 370.735 ms | H/J = 0.04x |
| 6. Storage setup / queue (overlap detail) | mean 0.241 / P50 0.083 / P99 2.101 ms | mean 8.332 / P50 0.458 / P99 161.311 ms | H/J = 0.03x |
| 7. Leader synchronous log persistence (overlap detail) | mean 3.001 / P50 1.523 / P99 22.693 ms | mean 6.585 / P50 1.247 / P99 197.500 ms | H/J = 0.46x |
| 8. First send to first successful ACK (overlap detail) | mean 10.270 / P50 7.791 / P99 42.718 ms | mean 39.219 / P50 10.773 / P99 460.703 ms | H/J = 0.26x |
| 9. Accepted to commit dispatch (overlap detail) | mean 27.442 / P50 19.394 / P99 143.268 ms | mean 42.455 / P50 12.620 / P99 465.949 ms | H/J = 0.65x |
| 10. Commit storage queue (overlap detail) | mean 0.248 / P50 0.065 / P99 2.675 ms | N/A — no separate commit-index file publication | N/A |
| 11. Commit metadata persistence (overlap detail) | mean 1.729 / P50 1.124 / P99 13.672 ms | N/A — no separate commit-index file publication | N/A |
| 12. Commit dispatch to business Apply (overlap detail) | mean 81.692 / P50 75.078 / P99 206.561 ms | mean 103.876 / P50 84.546 / P99 512.270 ms | H/J = 0.79x |

## Boundary definitions and interpretation

- Submission/admission: driver submit timestamp to HyperRaft index reservation or JRaft LogManager entry.
- Accepted-to-Apply: acceptance to application computation start; includes all native consensus and Apply scheduling.
- Storage queue: acceptance to synchronous log-storage invocation. Includes setup/locks before the invocation.
- Log persistence: full FileLogStorage append (HyperRaft) or RocksDBLogStorage append (JRaft), including internal locks. Batch latency is attributed to every covered request; it is not exclusive per-request CPU time.
- Replication: first native send to first successful covering acknowledgment. Includes follower storage and callback dispatch, not just network flight. HyperRaft uses cumulative match-index ACKs; JRaft uses acknowledged RPC ranges. These are first-response boundaries, not matched-peer RPC histograms.
- Commit dispatch: HyperRaft COMMIT_SUBMITTED after its durable/quorum checks; JRaft FSMCaller.onCommitted entry. This is a native handoff comparison, not identical internal algorithms.
- Commit storage queue and metadata publication: present in HyperRaft. JRaft has no corresponding independent committed-index file publication on this path; N/A does not mean consensus has zero cost.
- Commit-dispatch-to-Apply includes HyperRaft commit I/O plus scheduling/read/decode; JRaft includes FSM queue/read/decode. Commit detail is nested here, not additive.
- Computation and installation use contiguous timestamps in the same shared account implementation. Installation copies cumulative receipts/outbox, so it is state-history dependent.
- Delivery includes result encoding, native progress publication and benchmark completion polling. The adapters retain their different completion plumbing.
- The same driver requests a 0.1 ms park per loop; actual scheduling delay is included in measured latency, not assumed to equal 0.1 ms.

Two hosted samples per engine do not establish a production SLA or sole root cause. Instrumentation adds overhead; do not compare these TPS values directly with the uninstrumented four-way run.
Raw JFR, exported events, request-level stages, environment and checksums are retained beside this report.

## Individual samples

| Order | Engine | Requests | TPS | Whole-request mean ms |
|---:|---|---:|---:|---:|
| 1 | HYPERRAFT | 6028 | 597.728 | 106.367 |
| 2 | JRAFT | 3643 | 361.060 | 169.668 |
| 3 | JRAFT | 3953 | 392.698 | 160.966 |
| 4 | HYPERRAFT | 5310 | 528.354 | 120.530 |

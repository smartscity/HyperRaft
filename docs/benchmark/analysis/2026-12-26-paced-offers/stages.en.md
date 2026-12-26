# Appendix · Twelve write stages in the historical T and JRaft runs

[中文](stages.zh-CN.md) · [Original report](../2026-12-13-adaptive-ack/final-report.en.md) · [JRaft 1.4.1 source review](../2026-11-07-current-overview/source-comparison.md)

**This round collected no per-request stage timings.** The [26 December report](final-report.en.md) compares end-to-end results for historical T, the integrated main branch and the candidate configuration. The means and tails below all come from **13 December 2026**. T denotes seven experimental switches on the inputs corresponding to `0fb9972`. J denotes SOFA JRaft 1.4.1. Both the write path and driver changed by the integrated baseline `9942f59`. These historical timings cannot measure the effect of today's switch.

## Why send the next batch during the acknowledgement wait?

In the historical diagnostic run, T took **29.715 ms** on average from admission to the first send. All five batches went to leader storage before the first send. Of five commit advances, two shared an append and three needed separate syncs. This motivated an experiment in which followers start the next batch while the leader waits for acknowledgement of the preceding one. The leader can still combine its next write and the previous commit.

The [experiment design](../../../engineering/Paced-Offers-2026-12-26.md) permits one early offer during an existing wait. The leader may send one reserved full batch whose predecessor is already durable locally. This strategy requires the write pipeline and adaptive pacing. Multiple reservations keep their own path when enabled. Transport acceptance grants no vote. An early reply cannot advance commit beyond the leader's durable prefix. See [policy selection](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/WriteTuning.java), [reservation ownership](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReservations.java) and [peer window](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/PeerReplicationWindow.java).

Evaluate `pacedOffers` on the same integrated build with all other settings fixed. Compare throughput, P99, entries per batch and data and commit sync counts on the leader and followers. Sending sooner can lengthen stage 8 by moving the start earlier. To test whether waiting actually shrank, correlate first send, first valid acknowledgement, local durability and business start for the same request, then check stages 2, 9 and 12. This causal check is still pending. Aggregate physical counters alone cannot reconstruct those timestamps.

## Historical end-to-end timing with stage probes off

Three replicas on one host, one group, 64 in flight, 29-byte transfers and up to 32 entries per batch. Source-derived limits permit two data requests per peer. Actual occupancy is UNKNOWN. A separate fleet warmed up for 512 transfers. The two 1,024-transfer rounds ran in P → J → A → T order and its reverse. P used a fixed wait, A adapted to acknowledgement timing and J enabled synchronous log and metadata writes. Timing spans embedded issue to observation of the leader’s applied result, including drain. Throughput divides all successes by total elapsed time. Latency is in milliseconds.

| Preloaded | Engine | TPS | Mean | P99 | P99.9 | Process CPU ms/transfer |
|---:|---|---:|---:|---:|---:|---:|
| 0 | T | 450.552 | 139.829 | 217.553 | 238.734 | 5.017 |
| 0 | J | 443.217 | 141.653 | 220.728 | 220.801 | 2.315 |
| 4,096 | T | 678.788 | 90.526 | 153.608 | 201.607 | 1.887 |
| 4,096 | J | 423.780 | 145.901 | 256.896 | 287.553 | 1.721 |

With preloading, T led throughput by 127.66% and 17.36% in the individual rounds and 60.17% pooled. Only one round reached 50%. Empty-history throughput rose 1.65% while P99.9 rose 8.12%. Leader data sync time varied between rounds. The data cannot isolate the contributions of storage, scheduling and the JVM.

## Separate empty-history diagnostics with stage probes on

The archive matched 128 requests each for T (12-diag-after) and J (10-diag-jraft). Follow stages 1 → 9 → 12 → 3 → 4 → 5 within a single transfer. Stage 2 covers 9 and 12. Stages 6–8 fall within 9, and 10–11 within 12. Local log I/O and replication overlapped by 27.291 ms on T and 23.725 ms on J on average. Never add overlapping intervals or percentiles.

![Historical write path for profile T](path.en.svg)

[Diagram source](path.en.mmd)

**In the probe run T reached commit handoff sooner, yet started business work later.** Mean stage 9 was 34.795 ms shorter and stage 12 was 43.106 ms longer on T. Handoff semantics differ. Across the entire stage 2, T took 8.311 ms longer. Its diagnostic end-to-end mean was also higher. These spans cannot account for the preloaded throughput lead.

Means and P99 values are in milliseconds. Here J labels the archived control only. Differences use T minus J and percentages use J as denominator, before rounding. N/A denotes an unavailable comparable marker. Stage labels link to the historical details.

| Stage | T mean | J mean | Mean gap | T P99 | J P99 | P99 gap |
|---|---:|---:|---:|---:|---:|---:|
| Issue to result | 149.947 | 118.479 | +31.468 (+26.56%) | 213.891 | 134.891 | +79.000 (+58.57%) |
| [1 · Admission](../2026-12-13-adaptive-ack/final-report.en.md#p1) | 24.586 | 1.618 | +22.969 (+1419.75%) | 107.534 | 4.251 | +103.282 (+2429.39%) |
| [2 · Admission to business execution](../2026-12-13-adaptive-ack/final-report.en.md#p2) | 124.936 | 116.625 | +8.311 (+7.13%) | 161.095 | 134.521 | +26.574 (+19.75%) |
| [3 · Transfer computation](../2026-12-13-adaptive-ack/final-report.en.md#p3) | 0.058 | 0.067 | -0.009 (-13.73%) | 0.184 | 0.212 | -0.028 (-13.10%) |
| [4 · State installation](../2026-12-13-adaptive-ack/final-report.en.md#p4) | 0.049 | 0.060 | -0.011 (-18.56%) | 0.197 | 0.268 | -0.071 (-26.46%) |
| [5 · Result observation](../2026-12-13-adaptive-ack/final-report.en.md#p5) | 0.318 | 0.109 | +0.209 (+192.64%) | 0.944 | 0.289 | +0.655 (+226.99%) |
| [6 · Before log I/O](../2026-12-13-adaptive-ack/final-report.en.md#p6) | 29.350 | 14.334 | +15.016 (+104.76%) | 45.682 | 20.449 | +25.233 (+123.40%) |
| [7 · Leader log durability](../2026-12-13-adaptive-ack/final-report.en.md#p7) | 30.358 | 42.076 | -11.718 (-27.85%) | 70.684 | 57.598 | +13.086 (+22.72%) |
| [8 · Send to first successful ACK](../2026-12-13-adaptive-ack/final-report.en.md#p8) | 43.233 | 82.981 | -39.748 (-47.90%) | 48.587 | 96.394 | -47.807 (-49.60%) |
| [9 · Admission to commit handoff](../2026-12-13-adaptive-ack/final-report.en.md#p9) | 76.803 | 111.599 | -34.795 (-31.18%) | 82.413 | 134.029 | -51.617 (-38.51%) |
| [10 · Before commit I/O](../2026-12-13-adaptive-ack/final-report.en.md#p10) | 0.126 | N/A | N/A | 0.256 | N/A | N/A |
| [11 · Commit publication](../2026-12-13-adaptive-ack/final-report.en.md#p11) | 41.913 | N/A | N/A | 70.125 | N/A | N/A |
| [12 · Handoff to business execution](../2026-12-13-adaptive-ack/final-report.en.md#p12) | 48.133 | 5.027 | +43.106 (+857.52%) | 78.682 | 12.467 | +66.214 (+531.11%) |

## Dependencies and falsifiable checks

The order follows one request and shows nested intervals alongside their parent. Source establishes dependencies. The exclusive contribution of any mechanism is UNKNOWN. The proposed per-request checks below remain unmeasured in this round.

**1 · Admission** T has already reserved contiguous indices at admission. J has only entered the log manager. On T, 15.551 ms of admission overlapped storage on average. Bound earlier reservations and check for a longer stage 6 or index gaps.

**2 · Admission to business execution** Both stop at the start of business work. T spent less time in 9 and more in 12. Keep commit rules fixed, compare both endpoints and verify each entry applies once after commit.

**9 · Admission to commit handoff** T requires local durability, current term and quorum. J advances ballots on quorum. Keep the pacing policy fixed, toggle early sends, enforce voter and term checks and test whether any gain persists through stage 2.

**6 · Before log I/O** T waits for storage after reservation. The J disk consumer can combine submitted tasks. Split the wait around submission, track stages 1 and 6 together and preserve one writer per log.

**7 · Leader log durability** T forces the V2 journal. J writes synchronous RocksDB batches. T had a lower mean but higher P99. Keep durability fixed, group by actual sync size and check tail cost plus recovery of the durable prefix.

**8 · Send to first successful ACK** T uses Aeron and J uses Bolt. The first successful ACK includes follower persistence. Hold the window fixed, toggle follower coalescing alone and check stage 9 and acknowledged index ranges.

**12 · Handoff to business execution** T waits for commit visibility and Apply. J can coalesce notifications. This span includes 11. Hold persistence fixed and time queueing and preceding work after publication. Check ordering and missed wakes.

**10 · Before commit I/O** A standalone T update waits on storage. A combined update can use the current worker. Split both paths and check multi-group fairness and shutdown drain.

**11 · Commit publication** Three of five T updates ran separately and two shared an append. J lacks an equivalent per-advance write. Share a sync only for an eligible older prefix. Inject failure during that write and verify that no successor becomes visible and recovery retains the durable prefix.

**3 · Transfer computation** Both execute the same transfer. The mean gap is below 0.01 ms. Check allocation and repeated computation counts before comparing P99 and per-transfer results.

**4 · State installation** Both publish business state and receipts atomically. Empty history cannot establish cost at depth. Vary only the history layout and compare preloaded installation P99, balances and outbox replay.

**5 · Result observation** The T adapter polls progress and receipts. The J adapter receives a state machine callback. This distinction applies only to these adapters. Change only notification strategy, keep the same success boundary and check lost wakes, late receipts, CPU and P99.

## Measured controls and decisions

The following controls ran on 13 December. P used a fixed wait. A added adaptive acknowledgement waiting. T also changed idle polling, follower coalescing and batch selection. Read stages 1, 6, 9 and 12 together. From P to A, mean stage 1 fell from 41.788 to 22.478 ms while stage 6 rose from 16.150 to 27.335 ms. Against A, T had 1.22% lower timed empty-history throughput and 47.82% lower P99. With preloading, standalone commit sync counts fell from 22 to 19 on the leader and from 27 to 7 across both followers. Three settings changed together, preventing individual attribution. Keep T as the historical control. Separate effects on computation, installation and receipt observation remain untested.

The independent empty-history controls used 09-diag-before, 11-diag-middle and 12-diag-after. Cells show mean / P99 in milliseconds.

| Stage | P · Fixed wait | A · Adaptive wait | T · Seven switches |
|---|---:|---:|---:|
| 1 · Admission | 41.788 / 93.223 | 22.478 / 109.604 | 24.586 / 107.534 |
| 2 · To business start | 129.822 / 175.768 | 122.406 / 156.327 | 124.936 / 161.095 |
| 3 · Computation | 0.069 / 0.291 | 0.090 / 0.235 | 0.058 / 0.184 |
| 4 · Installation | 0.066 / 0.327 | 0.076 / 0.293 | 0.049 / 0.197 |
| 5 · Observation | 0.452 / 2.106 | 1.599 / 9.605 | 0.318 / 0.944 |
| 6 · Before log I/O | 16.150 / 44.130 | 27.335 / 47.924 | 29.350 / 45.682 |
| 7 · Leader log | 37.612 / 72.321 | 24.193 / 29.398 | 30.358 / 70.684 |
| 8 · Follower ACK | 63.477 / 91.896 | 42.776 / 65.512 | 43.233 / 48.587 |
| 9 · Commit handoff | 81.154 / 107.441 | 72.688 / 82.240 | 76.803 / 82.413 |
| 10 · Before commit I/O | 0.125 / 0.230 | 0.116 / 0.179 | 0.126 / 0.256 |
| 11 · Commit publication | 41.642 / 72.092 | 40.974 / 75.395 | 41.913 / 70.125 |
| 12 · Handoff to business start | 48.667 / 87.084 | 49.718 / 88.051 | 48.133 / 78.682 |

## Archive references

The measurement used `cc64a96` plus the archived source changes. The empty-history summary records each profile under `diagnostics.*.measured`. Archive checksums passed. These historical probes were not rerun.

- Empty · [Run manifest](../2026-12-13-adaptive-ack/evidence/empty/run.json) · [Statistics](../2026-12-13-adaptive-ack/evidence/empty/summary.json) · [Raw samples](../2026-12-13-adaptive-ack/evidence/empty/raw.zip) · [Source changes](../2026-12-13-adaptive-ack/evidence/empty/source-changes.zip)
- Preloaded · [Run manifest](../2026-12-13-adaptive-ack/evidence/history/run.json) · [Statistics](../2026-12-13-adaptive-ack/evidence/history/summary.json) · [Raw samples](../2026-12-13-adaptive-ack/evidence/history/raw.zip) · [Source changes](../2026-12-13-adaptive-ack/evidence/history/source-changes.zip)
- [Validation](../2026-12-13-adaptive-ack/evidence/validation.json) · [Checksums](../2026-12-13-adaptive-ack/evidence/SHA256SUMS)

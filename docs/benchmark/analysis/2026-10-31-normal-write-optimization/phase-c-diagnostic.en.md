# Phase C: diagnosis of pre-send gates

Actions [41179560531](https://github.com/smartscity/HyperRaft/actions/runs/41179560531) · 18 cases · 3 × B/C/J/J/C/B · EPYC 9V45 · 2 vCPU · Java 21 · native durability.

No new runtime optimization is measured here. Original d301fd7 and cache-retained 9942c13 use the same 9942c13 probes/harness; its production runtime equals Phase B 5e10100. The cross-run difference between 60.432 ms and 64.160 ms is not a replication optimization gain.

Full ZIP SHA256, raw manifests, source/binary identity, all eighteen complete timelines, absence of native-dump interference, history/replica checks and new peer/storage-slot coverage passed local revalidation. Remote correctness: baseline 2, candidate 3, Storage 59; Python 68, all passed. Formal capacity: NOT_COMPARABLE.

[Raw evidence and reproduction](../../evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/README.md) · [Complete comparison](../../evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/comparison.json)

## End-to-end and twelve positions

| Variant | N | Mean ms | P50 ms | P99 ms | P99.9 ms | Max ms |
|---|---:|---:|---:|---:|---:|---:|
| BASELINE | 54410 | 70.478 | 67.412 | 139.787 | 511.596 | 540.571 |
| CANDIDATE | 63474 | 60.432 | 56.812 | 127.053 | 420.336 | 432.483 |
| JRAFT | 72993 | 52.458 | 45.922 | 121.487 | 323.679 | 504.499 |

Each cell: Mean / P50 / P99, ms. Stages 1–5 partition the full path; 2 = 9 + 12. Stages 6–12 overlap or nest; never add percentiles.

| Position | Original HyperRaft | Cache HyperRaft | JRaft |
|---|---:|---:|---:|
| 1. Submission / admission queue | 1.553 / 1.001 / 8.990 | 2.753 / 1.056 / 33.361 | 0.299 / 0.050 / 2.931 |
| 2. Accepted to business Apply | 68.219 / 65.212 / 136.986 | 56.645 / 53.609 / 117.739 | 50.948 / 44.535 / 119.385 |
| 3. Business computation | 0.005 / 0.002 / 0.056 | 0.008 / 0.002 / 0.198 | 0.012 / 0.001 / 0.034 |
| 4. Immutable state installation | 0.396 / 0.265 / 2.038 | 0.704 / 0.511 / 2.817 | 0.754 / 0.368 / 4.360 |
| 5. Applied result to observed completion | 0.306 / 0.135 / 2.406 | 0.322 / 0.134 / 2.622 | 0.446 / 0.133 / 3.475 |
| 6. Storage setup / queue | 0.231 / 0.065 / 1.855 | 0.190 / 0.067 / 1.768 | 1.368 / 0.129 / 30.980 |
| 7. Leader synchronous log persistence | 1.678 / 1.193 / 6.521 | 1.938 / 1.389 / 8.370 | 0.831 / 0.344 / 3.747 |
| 8. First send to first successful ACK | 7.604 / 6.646 / 22.324 | 9.111 / 7.909 / 32.321 | 3.592 / 1.516 / 37.160 |
| 9. Accepted to commit dispatch | 26.474 / 23.393 / 75.335 | 29.179 / 26.498 / 81.781 | 3.836 / 1.704 / 37.339 |
| 10. Commit storage queue | 0.204 / 0.046 / 1.992 | 0.144 / 0.042 / 1.569 | N/A |
| 11. Commit metadata persistence | 1.302 / 0.930 / 4.734 | 1.447 / 0.962 / 5.997 | N/A |
| 12. Commit dispatch to business Apply | 41.745 / 39.099 / 113.404 | 27.466 / 21.694 / 91.663 | 47.111 / 41.460 / 115.307 |

![12 stages](phase-c-diagnostic-stages.en.svg)

## Pre-send waiting: overlapping storage-slot categories

The request window is RESERVED → first SENT, not an individual operation duration. A request can wait through several other append batches. Slots include worker submission, execution and owner completion consumption; they are not pure device time.

![Pre-send gates](phase-c-gates.en.svg)

| Mean ms | Original | Cache |
|---|---:|---:|
| preSendTotal | 18.852 | 20.046 |
| preSendStorageAPPEND | 15.302 | 15.556 |
| preSendStorageCOMMIT | 1.273 | 1.547 |
| preSendStorageREAD | 0.751 | 0.808 |
| preSendStorageUNKNOWN | 0.000 | 0.000 |
| preSendOutsideStorageSlots | 1.526 | 2.135 |
| preSendPostIoOwnerReturnOverlap | 2.445 | 2.109 |

The final row is nested inside the storage slots and is not additive. READ includes cache-hit replication reads and possible cold I/O. Outside time remains unresolved, not automatically JVM overhead. Every sample has complete slot boundaries and zero unknown slots.

## Are peer windows saturated?

| Entry-weighted opportunity | Original | Cache |
|---|---:|---:|
| OFFERED | 335 (0.308%) | 184 (0.145%) |
| PROGRESS | 73877 (67.889%) | 85330 (67.216%) |
| PROGRESS_AND_INFLIGHT | 34608 (31.803%) | 41434 (32.639%) |

OFFERED means the new batch can be sent directly. PROGRESS means nextIndex lags with no retained data request. PROGRESS_AND_INFLIGHT means both progress lag and a retained data flight. There are two peer opportunities per request, not twice as many requests or independent durations.

| Sample | E2E mean ms | Peer occupancy range | Send batch entries mean | Track → owner ACK mean ms | Data retries |
|---|---:|---:|---:|---:|---:|
| 1-1-BASELINE | 75.716 | 38.6%–43.5% | 19.932 | 9.724 | 0 |
| 1-6-BASELINE | 69.107 | 35.6%–40.4% | 18.996 | 7.838 | 0 |
| 2-1-BASELINE | 71.638 | 33.0%–37.8% | 20.980 | 8.356 | 0 |
| 2-6-BASELINE | 69.971 | 33.0%–37.2% | 21.441 | 8.269 | 0 |
| 3-1-BASELINE | 67.409 | 37.7%–39.8% | 20.620 | 8.465 | 0 |
| 3-6-BASELINE | 69.591 | 32.9%–38.2% | 20.990 | 8.173 | 0 |
| 1-2-CANDIDATE | 59.074 | 40.0%–41.4% | 25.833 | 9.780 | 0 |
| 1-5-CANDIDATE | 60.304 | 40.9%–45.8% | 25.832 | 10.630 | 0 |
| 2-2-CANDIDATE | 60.295 | 39.8%–44.0% | 26.167 | 10.421 | 0 |
| 2-5-CANDIDATE | 62.405 | 36.9%–40.0% | 25.649 | 9.693 | 0 |
| 3-2-CANDIDATE | 59.895 | 36.9%–40.7% | 25.947 | 9.484 | 0 |
| 3-5-CANDIDATE | 60.722 | 36.4%–40.2% | 25.699 | 9.413 | 0 |

The ACK interval includes transport, follower persistence and Leader response consumption, not network RTT. Equivalent JRaft window probes are unavailable; no zero or fabricated symmetric result is supplied. Slot and peer occupancy overlap.

## Source mechanism and next experiment

`ReplicaAgent.step` drains the inbox first and returns immediately when append starts persistence, skipping its final `scheduleReplication`. A ready peer in `LeaderReplicationFlow.pump` still needs a storage slot to read its catch-up batch. Cache reuse reduces actual read work but leaves this ordering intact.

```mermaid
flowchart LR
  subgraph BEFORE[Current path]
    direction TB
    A["Continuous append ingress"] --> B["Occupy the single storage slot"]
    B --> C["Step returns; replication read still queued"]
    C --> A
  end
  subgraph TRIAL[Candidate to measure]
    direction TB
    D["Actual inbox progress"] --> E["Prefer one ready replication turn"]
    E --> F["Return preference to inbox after replication progress"]
    F --> D
  end
  BEFORE ~~~ TRIAL
```

Decision: first test bounded alternating scheduling; defer multiple flights. Benefit is unknown. It may shorten pre-send waiting while reducing batch size, increasing forces or worsening admission/P99. Compare against the cache baseline on the same runner. The diagram is not a measured after-state.

Preserve single-flight identity/retry, current-term quorum, local durability and follower durable ACK. Controlled-storage tests must cover catch-up progress under append backlog, continued append progress and no new commit without ACK. Full regression and repeated timing decide retention.

CPU/off-CPU flame graphs, exact device service time and OS scheduling latency remain UNKNOWN. Disk/memory labels indicate participating mechanisms, not replacements for missing measurements.

## Operation evidence for the subsequent WAL/commit review

These means are per operation, unlike the request-weighted stages 7/11 above. Force is software call wall time. Residual includes writes, file operations, locks, CPU and scheduling; it is not exclusively open/close.

| Runtime | Append batches | Entries/append | Commit operations | Completed entries/commit |
|---|---:|---:|---:|---:|
| BASELINE | 25123 | 2.166 | 4094 | 13.290 |
| CANDIDATE | 22356 | 2.839 | 3602 | 17.622 |

| Runtime / operation | Wall mean ms | Contained force ms | Residual ms | Data / metadata / directory force count |
|---|---:|---:|---:|---:|
| BASELINE / IO_BEGIN | 1.494 | 0.986 | 0.508 | 25123 / 25123 / 25123 |
| BASELINE / COMMIT_IO_BEGIN | 1.250 | 0.788 | 0.462 | 0 / 4094 / 4094 |
| CANDIDATE / IO_BEGIN | 1.754 | 1.248 | 0.506 | 22356 / 22356 / 22356 |
| CANDIDATE / COMMIT_IO_BEGIN | 1.412 | 0.924 | 0.489 | 0 / 3602 / 3602 |

All three force types per append and metadata/directory force per commit remain intact. These observations do not authorize removing forces or deriving an end-to-end gain by amortization. Equivalent complete native RocksDB force counts are unavailable: N/A.

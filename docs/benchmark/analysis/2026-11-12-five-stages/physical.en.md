# Physical counts, CPU and heap allocation: how much work the changes removed

The complete ZIP SHA-256 matches the GitHub artifact. All 42 matrix files were re-extracted from full raw data and checked individually. Every one of 108 H replica windows records 4096 appends, with complete counter closure. Six J cases lack equivalent native counters and remain N/A. Each variant/workload pools three trials and 12288 requests.

[Raw counters](publication/physical-counters.json) · [Verification](publication/physical-verification.json) · [Full report](README.en.md)

## Physical totals

Leader DATA and append-batch counts happen to be equal in these samples. REPLICATION sums outbound replication-class messages from all three nodes (append, ACK and heartbeat), not UDP packets. Every H window has zero DIRECTORY force; this was already true before S5 and is not an S5 saving.

### fixed-default

| Version | Leader DATA / batches | Leader METADATA | Three-node DATA | Three-node METADATA | Three-node force total | Three-node outbound REPLICATION |
|---|---:|---:|---:|---:|---:|---:|
| H_BEFORE | 1030 | 1681 | 2140 | 2845 | 4985 | 2380 |
| H_S1 | 995 | 1616 | 2067 | 2727 | 4794 | 2270 |
| H_S2 | 869 | 1459 | 1876 | 2515 | 4391 | 2158 |
| H_S3 | 1074 | 1686 | 2117 | 2776 | 4893 | 2226 |
| H_S4 | 1049 | 1736 | 2143 | 2877 | 5020 | 2316 |
| H_AFTER | 1050 | 1567 | 2166 | 2733 | 4899 | 2382 |
| JRAFT | N/A | N/A | N/A | N/A | N/A | N/A |

### fixed-history

| Version | Leader DATA / batches | Leader METADATA | Three-node DATA | Three-node METADATA | Three-node force total | Three-node outbound REPLICATION |
|---|---:|---:|---:|---:|---:|---:|
| H_BEFORE | 951 | 1576 | 1990 | 2636 | 4626 | 2166 |
| H_S1 | 901 | 1524 | 1968 | 2633 | 4601 | 2252 |
| H_S2 | 934 | 1554 | 1985 | 2639 | 4624 | 2206 |
| H_S3 | 907 | 1531 | 1959 | 2633 | 4592 | 2258 |
| H_S4 | 872 | 1504 | 1946 | 2614 | 4560 | 2268 |
| H_AFTER | 901 | 1323 | 1947 | 2425 | 4372 | 2276 |
| JRAFT | N/A | N/A | N/A | N/A | N/A | N/A |

## S5 reduces pooled metadata forces, not in every trial

Pooled leader metadata forces fall from 1,736 to 1,567 (−9.74%) in the default workload and from 1,504 to 1,323 (−12.03%) with history. This supports a real reduction in metadata persistence operations after bounded commit coalescing/shared metadata publication. It is not an exact fusion hit rate: command identity/fusion counters are absent and batch formation/replication timing can also change counts.

Three-replica total forces improve by only 2.41% (5,020→4,899) and 4.12% (4,560→4,372), respectively. DATA forces do not fall: 2,143→2,166 and 1,946→1,947. Only part of metadata persistence was removed; data-log durability remains. Both workloads improve in only two of three trials; trial 2 regresses.

| Workload / trial | Leader METADATA S4 → final | Leader DATA / batches S4 → final | Three-node total forces S4 → final |
|---|---:|---:|---:|
| fixed-default / 1 | 571 → 490 | 346 → 331 | 1645 → 1526 |
| fixed-default / 2 | 573 → 574 | 356 → 379 | 1633 → 1724 |
| fixed-default / 3 | 592 → 503 | 347 → 340 | 1742 → 1649 |
| fixed-history / 1 | 524 → 417 | 305 → 286 | 1562 → 1408 |
| fixed-history / 2 | 481 → 486 | 284 → 338 | 1451 → 1540 |
| fixed-history / 3 | 499 → 420 | 283 → 277 | 1547 → 1424 |

Actual leader batches remain much smaller than the configured maximum of 32: default 11.714→11.703 entries and history 14.092→13.638 entries. Raising the cap alone does not create larger batches. Outbound replication-class messages increase slightly (2,316→2,382; 2,268→2,276), so this is not evidence of fewer network sends.

## S4 modestly lowers heap allocation; it is not zero GC

The table reports whole-JVM resources (three replicas plus driver), amortized over successful requests. Heap allocation is the ThreadMXBean Java-heap counter; direct/native/mmap allocation is not measured.

| Workload | Version | CPU ms / request | Heap KiB / request | GC collections / collector ms, all 3 trials |
|---|---|---:|---:|---:|
| fixed-default | H_S3 | 0.649414 | 19.736504 | 6 / 149 |
| fixed-default | H_S4 | 0.643717 | 19.377822 | 6 / 141 |
| fixed-default | H_AFTER | 0.641276 | 19.343125 | 6 / 137 |
| fixed-default | JRAFT | 0.402832 | 15.717303 | 6 / 64 |
| fixed-history | H_S3 | 0.396322 | 19.460155 | 6 / 43 |
| fixed-history | H_S4 | 0.386556 | 19.004841 | 6 / 36 |
| fixed-history | H_AFTER | 0.392253 | 19.053930 | 6 / 37 |
| fixed-history | JRAFT | 0.240885 | 15.716936 | 3 / 19 |

S4 vs S3 reduces heap allocation by 367.29 bytes/request (−1.82%) in default and 466.24 bytes/request (−2.34%) with history, with lower allocation in all three trials of each workload. This is a repeatable, modest reduction, not elimination. Pooled CPU decreases by 0.88% and 2.46%, but trial 1 increases in both workloads. GC still occurs. Without component allocation attribution, these whole-process changes cannot be assigned exclusively to network encoding/claim/direct-buffer behavior.

S5 vs S4 changes default heap/CPU by −0.18%/−0.38%, but history heap/CPU by +0.26%/+1.47%. Fewer forces are measured; universally lower CPU/allocation are not. Final H uses more process CPU and allocates more heap than J; collections still occur. These counters do not partition the E2E latency gap.

## Exact scope and limits

- **Window:** physical scrapes are sequential HTTP requests, so each replica has a different, wider-than-driver interval; exact scrape timestamps were not retained. They may include follower tail/heartbeats before that node’s after-scrape and exclude later work. Capturing 4096 entries on every replica closes the append population, not every subsequent commit/heartbeat. [NormalMatrixCase.java:48](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java#L48)
- **Warmup/history:** 512 warmup requests use a separate fleet in the same JVM; optional 4096-entry history precedes the baseline. Counts exclude that activity, but later JIT/heap/GC effects can persist. Resource snapshots bracket the driver and partly include capture overhead, excluding physical scrapes/final verification. [NormalMatrixCase.java:48](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java#L48) [MatrixResources.java:26](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixResources.java#L26)
- **Disk:** counters represent successful LogStorage FileChannel force returns, not all process/host fsync calls or device flushes. Call wall time may contain JVM/scheduling pauses. DURABLE markers are not force counts. [LogSegment.java:98](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java#L98) [LogMetadataJournal.java:174](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogMetadataJournal.java#L174)
- **Network:** outbound increments only when Aeron publication accepts a frame. Replication includes append requests, ACKs and heartbeats; outbound-only summation avoids double counting, but does not count UDP packets/retransmissions/remote receipt. [AeronPeerOutbound.java:122](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerOutbound.java#L122)
- **Observation overhead:** fixed workloads have no Java agent or request-stage probes but still run with `-Dbenchmark.observe=true`. H and J do not expose symmetric physical observation, and counter overhead was not isolated. These are not completely uninstrumented runs. [normal_five_changes.py:268](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_five_changes.py#L268)
- **Amortization is not attribution:** per-request force/CPU/bytes values divide window totals by successful requests. Parallel replica force time must not be added into request E2E, and these resource counters cannot apportion diagnostic or fixed-workload E2E gaps. Collector milliseconds are not an exact stop-the-world pause total.

## Suggested overview paragraph

**There is physical evidence of less work, but the gains are modest.** S4 lowers process heap allocation by about 2%; S5 lowers leader metadata forces by roughly 10%–12% and total three-replica forces by roughly 2%–4%. Neither data durability nor GC disappears. In the diagnostic cohort, result delivery (stage 5) is now the largest cross-engine difference; the roughly 6 ms disadvantage in stage 9 is almost offset by stage 12’s roughly 6 ms advantage. Prioritize the two batch barriers between finished business execution and client delivery. Network copies/direct buffers or stage 9 alone cannot explain the remaining gap. Physical counters and diagnostic timings come from different observations and must not be combined as an additive decomposition of fixed-workload E2E.

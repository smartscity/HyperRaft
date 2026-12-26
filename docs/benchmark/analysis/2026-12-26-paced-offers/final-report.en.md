# Commit coalescing and force waits · 2026-12-26

[中文](final-report.zh-CN.md) · [Twelve stages and dependency diagram](stages.en.md) · [Implementation and invariants](../../../engineering/Paced-Offers-2026-12-26.md)

## Overview

**The 50% lead over JRaft did not hold.** Original T led by 14.44% and 12.02%. Enabling early sends alone on the integrated build increased pooled preloaded throughput by 5.98% over its seven-option control and added 35.30 ms to P99. Empty-history throughput fell 2.42%. Retain the seven-option reference for repeat tests. Early sending remains off by default.

Measured and reviewed on 2026-12-26. Original T used clean `0fb9972`. Main used `9942f59` with seven production and benchmark files changed. Inputs matched at report time. The initial mixed-binary preflight stopped before launch because the fixed account driver changed. Each J uses its own group’s JARs. Compare within runs only. Test sources and reports fall outside the production input digest.

**Conditions** — Shared Mac, i7-9750H, 16 GiB, APFS, macOS 26.5.1, Homebrew JDK 21.0.12.1 and a 1 GiB heap. Fresh JVM per cell, three replicas, one group, UDP loopback and embedded ingress. A separate fleet warmed up for 512 writes. Closed loop of 64 outstanding 29-byte transfers, 1,024 timed after 4,096 verified writes or 4,096 timed from empty. Cap 32, no append wait. EFFECTIVE_V1 aligns two data requests per peer with native options 2 and 1. Actual occupancy is unknown. HyperRaft used the V2 journal. SOFA JRaft 1.4.1 synced logs and metadata. Physical counters on, stage probes off.

**Key** — T and M use the [same seven options](T.args) on historical and integrated builds respectively. P adds [early sending](paced.args) to M. S also enables [commitSharing and commitCarry](combined.args). C in the manifests denotes P or S. All are opt-in. J denotes JRaft from that run. Throughput divides successes by total elapsed time including drain. Latency covers issue through observation of a committed, applied result. Quantiles use nearest ranks over all raw samples. Latency and process CPU per request are in ms. Each round must strictly exceed 1.5 times its paired J.

| Run | Arm | First TPS | Reverse TPS | Pooled TPS | vs J | Mean | P99 | P99.9 | CPU/op |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
| [control](evidence/control.json) | T | 590.042 | 576.943 | 583.419 | +13.22% | 106.794 | 170.657 | 170.735 | 1.658 |
| [control](evidence/control.json) | J | 515.595 | 515.043 | 515.319 | — | 122.005 | 183.961 | 187.118 | 0.892 |
| [preload](evidence/preload.json) | M | 578.991 | 493.891 | 533.066 | +6.56% | 111.951 | 175.103 | 287.434 | 2.259 |
| [preload](evidence/preload.json) | P | 547.800 | 583.187 | 564.940 | +12.93% | 112.158 | 210.401 | 210.419 | 2.671 |
| [preload](evidence/preload.json) | J | 506.101 | 494.511 | 500.239 | — | 124.570 | 188.915 | 189.116 | 1.403 |
| [empty](evidence/empty.json) | M | 553.861 | 542.329 | 548.035 | +13.61% | 115.345 | 188.477 | 249.123 | 1.937 |
| [empty](evidence/empty.json) | P | 538.690 | 530.963 | 534.799 | +10.87% | 118.415 | 188.310 | 225.608 | 2.095 |
| [empty](evidence/empty.json) | J | 477.192 | 487.656 | 482.367 | — | 131.865 | 188.897 | 212.769 | 1.391 |
| [combined](evidence/combined.json) | M | 598.545 | 508.780 | 550.024 | +18.70% | 114.227 | 192.989 | 193.003 | 2.237 |
| [combined](evidence/combined.json) | S | 552.049 | 497.477 | 523.344 | +12.94% | 120.389 | 188.155 | 188.563 | 1.784 |
| [combined](evidence/combined.json) | J | 495.050 | 435.522 | 463.382 | — | 135.428 | 212.999 | 223.479 | 1.001 |

### Core positions and force waits

Cells show timed force count × mean ms, pooling both followers. Equivalent J counters are unavailable. These spans include scheduling and filesystem waits, and overlap network and other node activity. Do not sum them into latency.

| Run | Arm | Leader data | Leader metadata | Follower data | Follower metadata |
|---|---|---:|---:|---:|---:|
| control | T | 64 × 23.146 | 14 × 20.331 | 128 × 33.296 | 10 × 23.101 |
| preload | M | 66 × 25.555 | 6 × 45.458 | 132 × 32.587 | 26 × 27.538 |
| preload | P | 66 × 25.237 | 26 × 20.277 | 132 × 26.874 | 5 × 30.885 |
| empty | M | 256 × 25.266 | 60 × 22.890 | 513 × 33.995 | 37 × 25.803 |
| empty | P | 259 × 27.852 | 117 × 21.448 | 518 × 28.162 | 3 × 25.565 |
| combined | M | 66 × 25.307 | 13 × 20.944 | 132 × 34.754 | 19 × 29.922 |
| combined | S | 62 × 28.733 | 29 × 20.498 | 127 × 31.456 | 4 × 19.378 |

| [Positions](stages.en.md) | Available measurements | Comparison with J |
|---|---|---|
| Admission and memory queues 1, 6 | Issue includes waiting. Exclusive wait unknown | Included for both |
| Replication and follower durability 2, 7, 8, 9 | Follower forces above. Network and ACK waits unknown | No matching independent J markers |
| Leader log and commit 9, 10, 11, 12 | A piggybacked commit has no separate metadata force | J sync cost included in latency |
| Task queue, apply, state installation, result 3, 4, 5 | Process CPU includes client and server. Exclusive costs unknown | Both await business results |

Sequential path for one request is 1 → 9 → 12 → 3 → 4 → 5. Position 2 spans 9 and 12. Positions 6–8 nest in 9 and 10–11 in 12. Never add percentiles. The appendix uses separate 13 December diagnostics. Current stage times remain unknown.

## Experiment ledger and decision

| Archive | Order | Candidate vs J by round | Pooled 1.5× TPS | TPS / P99 vs M |
|---|---|---|---:|---|
| [control](evidence/control.zip) | T → J → J → T | +14.44% / +12.02% | 772.978 | — |
| [preload](evidence/preload.zip) | M → J → C → C → J → M | +8.24% / +17.93% | 750.358 | +5.98% / +20.16% |
| [empty](evidence/empty.zip) | C → J → M → M → J → C | +12.89% / +8.88% | 723.550 | -2.42% / -0.09% |
| [combined](evidence/combined.zip) | C → J → M → M → J → C | +11.51% / +14.23% | 695.073 | -4.85% / -2.50% |

While waiting for a majority on a previous batch, the leader can send its next full reservation. The early message can still advertise an older commit. In the preloaded comparison the two followers together went from 26 to 5 metadata forces, while the leader went from 6 to 26. With empty history the leader went from 60 to 117. Leader waits did not consistently decline. This timing can shift work between nodes. Aggregate counters cannot attribute a force to a request or isolate JVM, scheduling and disk variability.

S lets a due partial batch carry a commit and can consume one tracked reply for that same tail if it is the only barrier. Against its M control, leader metadata forces went from 13 to 29, throughput changed by -4.85% and P99 by -2.50%. Three switches changed together. Reject a default change and leave individual effects unresolved. Correlate replies with forces on an isolated host before testing whether early sends cost coalescing opportunities. Retain local durability, majority confirmation and leader apply. Distributed, remote-client and soak tests were not run.

## Evidence and replay

All 22 cells and 40,960 timed requests passed commit increment, acknowledged history, replica agreement and calculation placement checks with zero driver drops. Archives include plans, environments, JAR and source digests, changed inputs and individual requests. Local temporary paths were redacted. Each original environment digest is retained alongside the new digest. Raw matrices are unchanged.

[SHA256SUMS](evidence/SHA256SUMS) · [paired.py](evidence/paired.py) · [paired_native.py](evidence/paired_native.py) · [verify.py](verify.py)

Recompute from the repository root. Replay starts no JVM.

```sh
python3 -B docs/benchmark/analysis/2026-12-26-paced-offers/verify.py
```

T SHA-256 `3536d8c3fd22e791069de7059dfc90431c3199bba815e2f05a4ce34432bc75e5`

M/P/S SHA-256 `d464a991945686397f49043ccc4c7a26b6d747c50845751a6f6ec320e30e5155`

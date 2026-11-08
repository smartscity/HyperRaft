# Normal writes: default startup preparation and symmetric preload

Earlier reports remain intact. This report compares old-code cold first write A, candidate default startup S and additional symmetric explicit preload B on one Actions runner. All start fresh JVMs with empty business history and exactly one request; none uses a business warmup.

[GitHub Actions 42468333347](https://github.com/smartscity/HyperRaft/actions/runs/42468333347) · A `674ec3abe2d60bdb2c6638c888288ee89318ba69` · S/B `d81961d81de8a19d311ec6aa37c10ba0752aea73`.

**Implementation:** Runtime initializes four write-work types during replica assembly. The account application initializes computation types during state-machine construction for both engines. B additionally initializes a finite catalog of 34 H / 30 J types. Initialization performs no synthetic business work or prepare/apply calls. Persistence and Raft checks are unchanged.

**Named first-use class loading moved to startup, but default startup has not demonstrated a consistent probe-free first-write gain.** H three-trial probe-free mean is A 52.163 → S 54.626 ms (+4.72%); B is 41.579 ms (-20.29% versus A). B J is 14.730 ms: H remains 26.849 ms higher, or 2.82 times J.

## Overview: E2E first, then core resource positions

The following arithmetic means summarize the three independent first writes only, not steady-state means or a performance guarantee. P99 / P99.9 / throughput capacity are N/A.

| Metric | A ms | S ms | B ms | S − A | B − A |
|---|---:|---:|---:|---:|---:|
| H probe-free E2E | 52.163 | 54.626 | 41.579 | +2.463 ms / +4.72% | -10.585 ms / -20.29% |
| J probe-free E2E | 20.059 | 17.771 | 14.730 | -2.288 ms / -11.41% | -5.329 ms / -26.57% |
| H diagnostic 1.4 | 17.772 | 2.509 | 0.648 | -15.263 ms / -85.88% | -17.124 ms / -96.35% |
| H diagnostic 3 | 31.988 | 3.378 | 2.672 | -28.610 ms / -89.44% | -29.316 ms / -91.65% |
| J diagnostic 3 | 19.278 | 1.314 | 1.087 | -17.964 ms / -93.18% | -18.191 ms / -94.36% |

![A/S/B](changes.en.svg)

Figures consistently use trial 1; all three trials follow, without selecting the best. Positive changes are slower; negative changes are shorter. Three first writes do not establish P99, capacity or steady-state behavior.

### Probe-free E2E

| Engine | Trial | A ms | S ms | B ms | S − A | B − S |
|---|---:|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 54.707 | 52.453 | 34.405 | -2.254 ms / -4.12% | -18.048 ms / -34.41% |
| HYPERRAFT | 2 | 45.865 | 42.711 | 57.925 | -3.154 ms / -6.88% | +15.213 ms / +35.62% |
| HYPERRAFT | 3 | 55.917 | 68.714 | 32.406 | +12.797 ms / +22.89% | -36.308 ms / -52.84% |
| JRAFT | 1 | 17.171 | 18.623 | 16.223 | +1.452 ms / +8.46% | -2.400 ms / -12.89% |
| JRAFT | 2 | 20.986 | 21.080 | 16.536 | +0.094 ms / +0.45% | -4.545 ms / -21.56% |
| JRAFT | 3 | 22.019 | 13.609 | 11.431 | -8.410 ms / -38.20% | -2.178 ms / -16.00% |

### Diagnostic E2E

| Engine | Trial | A ms | S ms | B ms | S − A | B − S |
|---|---:|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 99.089 | 81.536 | 56.818 | -17.553 ms / -17.71% | -24.718 ms / -30.32% |
| HYPERRAFT | 2 | 90.990 | 49.742 | 51.951 | -41.248 ms / -45.33% | +2.209 ms / +4.44% |
| HYPERRAFT | 3 | 112.221 | 64.306 | 47.225 | -47.915 ms / -42.70% | -17.081 ms / -26.56% |
| JRAFT | 1 | 44.118 | 29.698 | 25.003 | -14.420 ms / -32.69% | -4.694 ms / -15.81% |
| JRAFT | 2 | 68.847 | 44.642 | 35.908 | -24.206 ms / -35.16% | -8.734 ms / -19.56% |
| JRAFT | 3 | 47.888 | 36.074 | 26.199 | -11.814 ms / -24.67% | -9.874 ms / -27.37% |

Probe-free and diagnostic samples use different JVMs and requests; subtraction cannot yield an exact per-stage observer tax. S/A includes Runtime and application startup preparation; B/S isolates additional catalog preload. Both account constructors changed, so the entire difference cannot be credited to the four Runtime types.

### Default startup S: core positions

![S overview](S-default/overview.en.svg)

### Symmetric preload B: core positions

![B overview](B-preload/overview.en.svg)

![legend](B-preload/legend.en.svg)

![timeline](B-preload/timeline.en.svg)

Icons identify network, disk, memory, threads or JVM participation, not pure resource service time. Unknown parts remain UNKNOWN. E2E = 1 → 9 → 12 → 3 → 4 → 5; 2 = 9 + 12; 9 includes 8; 12 includes 10/11. Resource rows can overlap and must not be summed.

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["1. Admission / memory and scheduling<br/>9.707 ms"]
    H9["9. Accepted to commit dispatch<br/>25.204 ms"]
    H12["12. Commit dispatch to business Apply<br/>8.194 ms"]
    H3["3. Business computation<br/>1.209 ms"]
    H4["4. State installation<br/>2.910 ms"]
    H5["5. Result delivery / observation<br/>9.594 ms"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["1. Admission / memory and scheduling<br/>4.820 ms"]
    J9["9. Accepted to commit dispatch<br/>12.619 ms"]
    J12["12. Commit dispatch to business Apply<br/>2.009 ms"]
    J3["3. Business computation<br/>0.993 ms"]
    J4["4. State installation<br/>2.036 ms"]
    J5["5. Result delivery / observation<br/>2.527 ms"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
```

### Focus: measured changes in 1.4 and 3

#### 1.4

| Engine | Trial | A ms | S ms | B ms | S − A | B − A | B − S |
|---|---:|---:|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 22.436 | 2.522 | 0.616 | -19.915 ms / -88.76% | -21.821 ms / -97.26% | -1.906 ms / -75.59% |
| HYPERRAFT | 2 | 17.598 | 1.165 | 0.638 | -16.433 ms / -93.38% | -16.961 ms / -96.38% | -0.527 ms / -45.25% |
| HYPERRAFT | 3 | 13.281 | 3.841 | 0.691 | -9.440 ms / -71.08% | -12.590 ms / -94.80% | -3.149 ms / -82.01% |
| JRAFT | 1 | N/A | N/A | N/A | N/A | N/A | N/A |
| JRAFT | 2 | N/A | N/A | N/A | N/A | N/A | N/A |
| JRAFT | 3 | N/A | N/A | N/A | N/A | N/A | N/A |

#### 3

| Engine | Trial | A ms | S ms | B ms | S − A | B − A | B − S |
|---|---:|---:|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 28.090 | 0.035 | 1.209 | -28.055 ms / -99.88% | -26.881 ms / -95.70% | +1.174 ms / +3362.97% |
| HYPERRAFT | 2 | 19.743 | 5.725 | 0.597 | -14.018 ms / -71.00% | -19.146 ms / -96.98% | -5.128 ms / -89.57% |
| HYPERRAFT | 3 | 48.131 | 4.374 | 6.209 | -43.757 ms / -90.91% | -41.922 ms / -87.10% | +1.835 ms / +41.96% |
| JRAFT | 1 | 18.786 | 0.512 | 0.993 | -18.274 ms / -97.27% | -17.793 ms / -94.72% | +0.481 ms / +93.91% |
| JRAFT | 2 | 24.006 | 2.081 | 1.555 | -21.925 ms / -91.33% | -22.450 ms / -93.52% | -0.526 ms / -25.26% |
| JRAFT | 3 | 15.043 | 1.349 | 0.713 | -13.694 ms / -91.03% | -14.330 ms / -95.26% | -0.636 ms / -47.15% |

J has no separately measured same-boundary 1.4; N/A is not absence of checks or indexing. See [findings and validation](findings.en.md) for startup loading evidence and remaining gaps.

### Where the cost moves: separate startup timing

| Profile | Engine | Trial | S startup ms | B startup ms | B preload ms |
|---|---|---:|---:|---:|---:|
| probe-free | HYPERRAFT | 1 | 5720.006 | 6077.351 | 19.574 |
| probe-free | HYPERRAFT | 2 | 5158.414 | 5836.324 | 19.174 |
| probe-free | HYPERRAFT | 3 | 5254.379 | 5112.123 | 20.638 |
| probe-free | JRAFT | 1 | 4945.957 | 5129.097 | 183.126 |
| probe-free | JRAFT | 2 | 4832.302 | 5111.123 | 189.802 |
| probe-free | JRAFT | 3 | 4707.841 | 5010.374 | 178.166 |
| diagnostic | HYPERRAFT | 1 | 8938.902 | 8428.814 | 681.620 |
| diagnostic | HYPERRAFT | 2 | 8190.407 | 7749.200 | 654.795 |
| diagnostic | HYPERRAFT | 3 | 7596.816 | 7473.363 | 698.488 |
| diagnostic | JRAFT | 1 | 7320.074 | 6738.606 | 1043.438 |
| diagnostic | JRAFT | 2 | 6833.241 | 7347.000 | 1004.131 |
| diagnostic | JRAFT | 3 | 7215.133 | 6858.134 | 1067.580 |

Startup runs from Java main entry to readiness, including fleet creation, election and 500 ms stability observation; it is not pure loading. B preload is inside B startup, not additive. The old binary has no startup-start marker, so A startup is N/A; request savings cannot be claimed to move one-for-one into startup.

![startup order](flow.startup.en.svg)

## Detail: positions 1–12 and their substeps

Each table compares diagnostic trial 1 against the matching JRaft variant. Substep charts show default S and additional B. Self wall excludes measured child calls but may include uncovered methods, scheduling, loading or probes; it is not pure CPU. Each variant retains all three trials in complete-calls.tsv.

### 1. Admission

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 31.673 | 4.868 | +26.805 ms / +550.59% |
| S | 22.737 | 8.655 | +14.082 ms / +162.69% |
| B | 9.707 | 4.820 | +4.887 ms / +101.39% |

**Attribution status.** Initialization placement changed; A/S/B quantify this interval. Multiple types changed together, so no single class receives exclusive causal credit.

**Work and mechanism.** Requests enter a queue, are extracted, create a work object, pass checks and reserve indexes. Appends previously loaded on its first request; Runtime now initializes it during replica assembly. JRaft creates its own queue consumer at startup and does not use this H work type. J admission also ends earlier at log-manager entry, so the entire gap is not queue superiority.

**Next optimization.** S tests default initialization; B tests additional explicit class preload. A lower 1.4 is a shorter interval, not automatically a probe-free gain. For remaining cost, separate submit, publication, extraction and reserve, then instrument the largest uncovered call.

**Tested / ruled-out scope.** Historical T1 wakeup, T3 combination and T6 lock experiments concern sustained load, not these first writes. Pre-admission and autonomous storage consumption already exist and are unchanged.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 1](S-default/leaves-1.en.svg)

**B**

![B 1](B-preload/leaves-1.en.svg)

### 2. Accepted to business Apply

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 31.042 | 15.604 | +15.438 ms / +98.94% |
| S | 38.507 | 15.635 | +22.872 ms / +146.29% |
| B | 33.398 | 14.628 | +18.770 ms / +128.31% |

**Attribution status.** This is containment; there is no independent position-2 cause. Attribute work through 9 and 12.

**Work and mechanism.** This is position 9 plus 12, from acceptance until business computation. It is an enclosing span, not extra work.

**Next optimization.** Trace the gap through send/ACK in 9 and commit file/decoding in 12. Check both position 2 and probe-free E2E so moving costs between labels is not mistaken for a gain.

**Tested / ruled-out scope.** Only initialization placement changes here; replication, commit order and Apply scheduling are unchanged.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

### 3. Business computation

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 28.090 | 18.786 | +9.305 ms / +49.53% |
| S | 0.035 | 0.512 | -0.477 ms / -93.18% |
| B | 1.209 | 0.993 | +0.216 ms / +21.76% |

**Attribution status.** Initialization placement changed; A/S/B quantify this interval. Multiple types changed together, so no single class receives exclusive causal credit.

**Work and mechanism.** Both engines use the same account computation. AccountComputation previously initialized on first invocation, charging loading to computation. Account-state-machine construction now initializes the computation types on both sides. This is application-owned preparation, not automatic Runtime initialization of arbitrary user business classes.

**Next optimization.** S/A measures constructor preparation; B/S measures additional explicit preload. Remaining prepare, allocations and uncovered calls may still trigger lambdas, JIT or scheduling. Class.forName executes no business method and does not finish JIT. Next inspect method self wall and CPU rather than labeling all cost account-algorithm work.

**Tested / ruled-out scope.** Qualification verifies no earlier business request, prepare/apply or history. No hidden warmup write was used. Business checks and state semantics were not reduced.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 3](S-default/leaves-3.en.svg)

**B**

![B 3](B-preload/leaves-3.en.svg)

### 4. State installation

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 0.234 | 2.609 | -2.375 ms / -91.05% |
| S | 0.723 | 3.114 | -2.391 ms / -76.78% |
| B | 2.910 | 2.036 | +0.874 ms / +42.94% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** Both install the same result into in-memory account state, receipts and outbox using SHARED history.

**Next optimization.** Inspect history updates and copying only if independent samples consistently show excess cost. A single faster sample does not prove engine-wide memory superiority; another replica may initialize shared classes first.

**Tested / ruled-out scope.** State installation and history strategy are unchanged. Existing SHARED behavior is not a new gain.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 4](S-default/leaves-4.en.svg)

**B**

![B 4](B-preload/leaves-4.en.svg)

### 5. Result delivery / observation

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 8.051 | 2.251 | +5.800 ms / +257.62% |
| S | 19.534 | 1.781 | +17.752 ms / +996.59% |
| B | 9.594 | 2.527 | +7.068 ms / +279.72% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** After account execution, the caller must obtain the result. H's adapter polls completion; J uses a state-machine callback. Both include result codecs. Poll self wall accumulates multiple checks, not one sleep or a universal H client design.

**Next optimization.** If still large, independently compare notification versus polling and direct result delivery versus codecs, preserving receipt/error/leadership ownership.

**Tested / ruled-out scope.** B preloads some codec types, but removes no codec work and changes neither callback nor polling. Those optimizations are NOT RUN.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 5](S-default/leaves-5.en.svg)

**B**

![B 5](B-preload/leaves-5.en.svg)

### 6. Log preparation and queue

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 7.793 | 3.711 | +4.082 ms / +109.98% |
| S | 5.144 | 1.723 | +3.421 ms / +198.51% |
| B | 15.988 | 3.040 | +12.948 ms / +425.94% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** Acceptance to storage start includes task construction, replication registration, enqueue and handoff. Storage can start before the enqueue call returns; that entire producer call is not queue residence. J also includes index assignment and memory registration here.

**Next optimization.** Separate preparation before enqueue, publication and waiting after publication. Optimize the measured large part. Method wall time includes initialization and preemption, not just CPU.

**Tested / ruled-out scope.** Queue capacity, pools, notification and storage concurrency are unchanged. The historical sole-slot explanation cannot account for all current time.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 6](S-default/leaves-6.en.svg)

**B**

![B 6](B-preload/leaves-6.en.svg)

### 7. Leader log persistence

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 5.981 | 1.550 | +4.431 ms / +285.88% |
| S | 11.364 | 3.517 | +7.846 ms / +223.07% |
| B | 4.728 | 2.883 | +1.845 ms / +63.98% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** Leader persistence includes encoding, file writes and force. Force wall time includes JVM, OS and filesystem waits; it is not pure device service.

**Next optimization.** Compare write, force and metadata replacement calls. One first write cannot establish batch throughput. Any coalesced metadata write or reduced copy requires a separate experiment with synchronous durability preserved.

**Tested / ruled-out scope.** H file logging and J RocksDB differ. Neither persistence nor force changed here; observed movement is not a new disk-algorithm improvement.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 7](S-default/leaves-7.en.svg)

**B**

![B 7](B-preload/leaves-7.en.svg)

### 8. First send to ACK

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 11.230 | 6.711 | +4.519 ms / +67.33% |
| S | 16.475 | 7.284 | +9.191 ms / +126.17% |
| B | 8.456 | 7.635 | +0.821 ms / +10.75% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** First send to ACK is not pure network. It includes send preparation, transport, follower scheduling/persistence, reply and leader ACK consumption. H can correlate the responder; uncorrelated J details remain UNKNOWN rather than using an arbitrary follower's persistence.

**Next optimization.** Use the largest correlated segment to choose transport, disk or consumer-thread work. Require E2E improvement; moving ACK handling between threads does not remove work.

**Tested / ruled-out scope.** Aeron/TCP, replication window, batch size and ACK protocol are unchanged. Network icons identify participation, not pure transit.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 8](S-default/leaves-8.en.svg)

**B**

![B 8](B-preload/leaves-8.en.svg)

### 9. Accepted to commit dispatch

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 19.254 | 14.251 | +5.003 ms / +35.10% |
| S | 21.738 | 11.867 | +9.871 ms / +83.18% |
| B | 25.204 | 12.619 | +12.585 ms / +99.73% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** Acceptance to commit dispatch consists of before-send, first-send-to-ACK (position 8), then ACK-to-commit progression. Position 8 is already inside 9. Local log persistence may overlap replication.

**Next optimization.** If before-send grows, inspect assembly, first type initialization and eligibility. Inspect completion consumption/commit progression only when after-ACK grows. Do not call the whole span waiting for a previous round: the test excludes prior business, not startup maintenance or scheduling.

**Tested / ruled-out scope.** Only preparation timing changes. Send-prefix eligibility, term checks and commit rules remain; safety checks cannot be deleted to match a diagram.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 9](S-default/leaves-9.en.svg)

**B**

![B 9](B-preload/leaves-9.en.svg)

### 10. Commit preparation and queue

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 0.135 | N/A | N/A |
| S | 0.666 | N/A | N/A |
| B | 0.325 | N/A | N/A |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** H prepares and hands off a commit-position persistence task. J lacks the same independent commit-file task; N/A does not mean zero commit work in J.

**Next optimization.** If it grows, separate construction, publication and consumer start before testing bounded notification coalescing.

**Tested / ruled-out scope.** This task path is unchanged; no dedicated or per-group pools were added.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 10](S-default/leaves-10.en.svg)

**B**

![B 10](B-preload/leaves-10.en.svg)

### 11. Commit position persistence

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 1.954 | N/A | N/A |
| S | 4.246 | N/A | N/A |
| B | 2.036 | N/A | N/A |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** After quorum, H separately persists the commit position. J advances its in-memory commit position and hands off to the FSM without the corresponding file write. This is a real additional serial dependency in H.

**Next optimization.** Reducing it requires a separate design for coalesced writes or recovery-derived boundaries, followed by acknowledged-success and crash-recovery checks. This experiment does not prove it can simply be removed.

**Tested / ruled-out scope.** Persistence format, force and recovery protocol are unchanged. Commit metadata coalescing is NOT RUN.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 11](S-default/leaves-11.en.svg)

**B**

![B 11](B-preload/leaves-11.en.svg)

### 12. Commit dispatch to business Apply

| Variant | H ms | J ms | H − J |
|---|---:|---:|---:|
| A | 11.788 | 1.353 | +10.435 ms / +771.50% |
| S | 16.769 | 3.768 | +13.001 ms / +345.02% |
| B | 8.194 | 2.009 | +6.184 ms / +307.83% |

**Attribution status.** The path mechanism is source-confirmed; this experiment does not independently change it. Exclusive causes of numerical movement remain UNKNOWN, not algorithm superiority.

**Work and mechanism.** After dispatch, H goes through 10/11, owner acknowledgement, decoding and business computation. J lacks H's commit file but still advances its FSM, decodes and hands off. Decoding is execution, not all waiting.

**Next optimization.** Separate commit persistence, acknowledgement/handoff and decode/read. Prioritize measured large parts; a wakeup cannot eliminate active decoding. B loads codec types without executing decode beforehand.

**Tested / ruled-out scope.** Apply order and success semantics are unchanged. Commit-file redesign, notification and reduced decoding need independent tests; combined changes cannot be credited to one mechanism.

Evidence: the table uses matching `stages` in `preload-summary.json`; subcharts use `atomic.regions` and complete call tables. Boundaries match the [original cold-first-write diagnosis](../2026-11-08-atomic-write/final-report.en.md).

**S**

![S 12](S-default/leaves-12.en.svg)

**B**

![B 12](B-preload/leaves-12.en.svg)

## Complete data, reproduction and limits

One hosted machine, three replicas in one JVM; H Aeron / J native TCP; embedded client excludes client network RPC. Window 1, batch 32 / 48 KiB, SHARED and J sync/syncMeta/pipeline remain fixed. Fresh JVM loading, JIT and OS scheduling still vary.

- [A complete leaves](A-cold/leaf-index.en.md)
- [S complete leaves](S-default/leaf-index.en.md)
- [B complete leaves](B-preload/leaf-index.en.md)
- [preload-summary.json](preload-summary.json) / [comparison.json](comparison.json)
- [Source and evidence map](source-map.md)
- [All trials and all stage changes](stage-comparison.tsv)
- [A calls](A-cold/complete-calls.tsv) / [S calls](S-default/complete-calls.tsv) / [B calls](B-preload/complete-calls.tsv)
- [Findings and actual validation](findings.en.md)
- [Previous cold-first-write report](../2026-11-08-atomic-write/final-report.en.md)

```bash
python3 -B scripts/benchmark/normal_preload.py validate --output /path/to/artifact/measurement --report /tmp/preload-validated
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/figures.py docs/benchmark/analysis/2026-11-08-preload
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/startup_evidence.py docs/benchmark/analysis/2026-11-08-preload /path/to/artifact/measurement
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/report.py docs/benchmark/analysis/2026-11-08-preload
python3 -B docs/benchmark/analysis/2026-11-08-preload/generation/findings.py docs/benchmark/analysis/2026-11-08-preload
```

### Previous report versus this run's A control

A reruns the old report's code on this run's machine. Original observations are retained below. Different runs may change machines or scheduling; do not subtract them to claim gains. S/A and B/A use this run's same-host controls.

| Engine | Trial | Old probe-free E2E ms | Old diagnostic E2E ms | Old 1.4 ms | Old 3 ms |
|---|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 40.426 | 132.629 | 40.578 | 39.345 |
| HYPERRAFT | 2 | 62.993 | 113.812 | 28.751 | 28.460 |
| HYPERRAFT | 3 | 82.472 | 103.032 | 15.329 | 47.028 |
| JRAFT | 1 | 18.138 | 55.851 | N/A | 21.917 |
| JRAFT | 2 | 17.140 | 52.928 | N/A | 22.087 |
| JRAFT | 3 | 18.685 | 45.354 | N/A | 17.765 |

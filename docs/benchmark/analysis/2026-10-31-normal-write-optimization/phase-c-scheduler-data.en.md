# Phase C: three same-runner repetitions

[GitHub Actions 41183719936](https://github.com/smartscity/HyperRaft/actions/runs/41183719936)

All times in ms; cells show Mean / P50 / P99. Pooled quantiles use complete raw requests, never averaged quantiles.

| Position | Cache baseline HyperRaft | Scheduler candidate HyperRaft | JRaft | Candidate mean delta |
|---|---|---|---|---|
| Whole request | 121.210 / 111.941 / 305.367 | 116.298 / 104.095 / 285.672 | 81.435 / 77.423 / 167.572 | -4.911 |
| Submission / admission queue | 3.511 / 1.711 / 27.656 | 5.077 / 3.547 / 27.135 | 0.484 / 0.148 / 4.319 | +1.566 |
| Accepted to business Apply | 115.520 / 106.962 / 285.659 | 108.886 / 96.679 / 274.464 | 79.145 / 75.026 / 164.412 | -6.635 |
| Business computation | 0.047 / 0.010 / 0.855 | 0.046 / 0.011 / 0.811 | 0.037 / 0.005 / 0.895 | -0.000 |
| Immutable state installation | 1.408 / 1.053 / 5.998 | 1.455 / 1.096 / 5.789 | 1.104 / 0.457 / 5.491 | +0.047 |
| Applied result to observed completion | 0.724 / 0.305 / 5.171 | 0.834 / 0.429 / 4.963 | 0.665 / 0.255 / 4.610 | +0.111 |
| Storage setup / queue | 0.432 / 0.164 / 3.641 | 0.674 / 0.206 / 4.344 | 0.724 / 0.242 / 4.520 | +0.242 |
| Leader synchronous log persistence | 3.109 / 2.316 / 10.342 | 3.721 / 2.836 / 10.574 | 1.048 / 0.650 / 4.868 | +0.611 |
| First send to first successful ACK | 13.376 / 12.102 / 35.581 | 15.645 / 13.607 / 39.434 | 4.878 / 3.577 / 22.180 | +2.268 |
| Accepted to commit dispatch | 43.179 / 36.911 / 136.061 | 25.524 / 22.077 / 64.365 | 5.300 / 3.919 / 24.904 | -17.655 |
| Commit storage queue | 0.286 / 0.107 / 2.245 | 0.300 / 0.113 / 2.447 | N/A | +0.014 |
| Commit metadata persistence | 2.162 / 1.544 / 6.379 | 2.240 / 1.906 / 6.461 | N/A | +0.078 |
| Commit dispatch to business Apply | 72.341 / 58.943 / 256.675 | 83.361 / 72.552 / 249.734 | 73.845 / 69.441 / 159.660 | +11.020 |

Rows 1–5 partition the whole request; 2=9+12. Other intervals overlap. Fixed-inflight, growing-history hosted diagnostics do not establish fixed-arrival latency or formal capacity.

![12 stages](phase-c-scheduler-stages.en.svg)

## Per-sample distributions

| Round / position | Runtime | Requests | TPS | Mean / P50 / P99 ms |
|---|---|---|---|---|
| 1 / 1 | BASELINE | 5167 | 510.152 | 123.999 / 111.841 / 259.871 |
| 1 / 2 | CANDIDATE | 6535 | 633.790 | 99.298 / 83.522 / 286.819 |
| 1 / 3 | JRAFT | 7795 | 769.889 | 82.326 / 74.435 / 153.492 |
| 1 / 4 | JRAFT | 7592 | 752.218 | 84.236 / 83.843 / 147.873 |
| 1 / 5 | CANDIDATE | 5395 | 531.691 | 118.688 / 106.123 / 309.827 |
| 1 / 6 | BASELINE | 5177 | 515.012 | 123.382 / 111.923 / 336.028 |
| 2 / 1 | BASELINE | 5846 | 576.808 | 109.653 / 103.997 / 265.995 |
| 2 / 2 | CANDIDATE | 5259 | 519.577 | 121.646 / 122.013 / 269.689 |
| 2 / 3 | JRAFT | 7350 | 731.648 | 86.801 / 82.884 / 182.933 |
| 2 / 4 | JRAFT | 8509 | 843.545 | 74.999 / 72.137 / 143.506 |
| 2 / 5 | CANDIDATE | 5779 | 572.193 | 110.483 / 103.962 / 209.721 |
| 2 / 6 | BASELINE | 5340 | 532.069 | 119.656 / 105.898 / 328.185 |
| 3 / 1 | BASELINE | 4861 | 482.872 | 131.219 / 125.565 / 336.180 |
| 3 / 2 | CANDIDATE | 5115 | 506.186 | 125.057 / 114.578 / 266.648 |
| 3 / 3 | JRAFT | 8189 | 811.963 | 77.929 / 74.239 / 180.145 |
| 3 / 4 | JRAFT | 7654 | 758.237 | 83.501 / 77.317 / 178.967 |
| 3 / 5 | CANDIDATE | 5006 | 492.629 | 128.062 / 110.993 / 426.656 |
| 3 / 6 | BASELINE | 5273 | 520.493 | 121.502 / 117.663 / 256.264 |

## Between-sample dispersion

| Runtime | Mean min–max / CV | P99 min–max / CV | TPS min–max |
|---|---|---|---|
| BASELINE | 109.653–131.219 / 5.79% | 256.264–336.180 / 13.49% | 482.872–576.808 / 5.94% |
| CANDIDATE | 99.298–128.062 / 9.09% | 209.721–426.656 / 24.61% | 492.629–633.790 / 9.63% |
| JRAFT | 74.999–86.801 / 5.34% | 143.506–182.933 / 10.98% | 731.648–843.545 / 5.37% |

## Retrieval and task evidence

| Runtime | Logical reads | Segment calls | Inferred hit rate | Read wall mean ms | Storage monitor ≥1ms total ms | Apply tasks | Mean entries/task |
|---|---|---|---|---|---|---|---|
| BASELINE | 31664 | 0 | 100.00% | 0.010049 | 54.901 | 615 | 51.486 |
| CANDIDATE | 33089 | 0 | 100.00% | 0.008294 | 24.915 | 550 | 60.162 |

Read wall time measures individual operations; monitor totals are thresholded. Task queue residence is not per-request stage 12. Missing JRaft retrieval probes are not zero.

## Intersections with request wait windows

| Interval | BASELINE mean ms | CANDIDATE mean ms | JRAFT mean ms |
|---|---|---|---|
| acceptedToFirstSend | 29.726386 | 9.806943 | 0.385315 |
| afterCallbackOverlap | 69.576827 | 80.503699 | N/A |
| commitCallbackOverlap | 0.316468 | 0.317175 | N/A |
| commitIoOverlap | 2.162427 | 2.240448 | N/A |
| commitQueueOverlap | 0.285506 | 0.299937 | N/A |
| dispatchToCompute | 72.341229 | 83.361259 | 73.844923 |
| durableAndAckToCommitDispatch | 0.076266 | 0.072750 | N/A |
| leaderExecuteOverlap | 62.021288 | 72.288661 | N/A |
| leaderReadOverlap | 0.381009 | 0.321998 | N/A |
| previousBusinessOverlap | 60.441158 | 70.289479 | 66.164495 |
| uncovered | 9.938932 | 10.750600 | 7.680428 |

Intersections show concurrent work, not independent causal proof. An existing Apply task can precede the owner callback; commit categories are clipped by exact interval intersection.

## Provenance

- BASELINE: `9942c1373eb206685d3323eb942062f3d33f268b`; tree SHA256 `35ca5acdfd0c593dcf7f87195a89763c6f97e2ba06d90ae040a5c2b42b11a229`
- CANDIDATE: `7ee17c9e2c440f8ebad36de0de2efbb5eb554340`; tree SHA256 `ec85678c5ae4b752a58aded7b7ac625718e4d3ee4bc33e306cca8974570f44f0`
- Common harness: `7ee17c9e2c440f8ebad36de0de2efbb5eb554340`

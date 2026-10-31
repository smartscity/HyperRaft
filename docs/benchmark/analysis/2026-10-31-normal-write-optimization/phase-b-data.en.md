# Phase B: three same-runner repetitions

[GitHub Actions 41176102542](https://github.com/smartscity/HyperRaft/actions/runs/41176102542)

All times in ms; cells show Mean / P50 / P99. Pooled quantiles use complete raw requests, never averaged quantiles.

| Position | Original HyperRaft | Cache candidate HyperRaft | JRaft | Candidate mean delta |
|---|---|---|---|---|
| Whole request | 70.974 / 67.932 / 146.181 | 64.160 / 60.392 / 126.715 | 50.863 / 45.526 / 122.317 | -6.814 |
| Submission / admission queue | 1.422 / 0.889 / 7.460 | 2.225 / 0.973 / 31.488 | 0.299 / 0.049 / 2.764 | +0.803 |
| Accepted to business Apply | 68.820 / 65.894 / 143.775 | 60.845 / 57.073 / 124.037 | 49.349 / 44.169 / 120.077 | -7.975 |
| Business computation | 0.007 / 0.002 / 0.069 | 0.011 / 0.002 / 0.227 | 0.011 / 0.001 / 0.030 | +0.003 |
| Immutable state installation | 0.416 / 0.278 / 2.099 | 0.770 / 0.602 / 2.754 | 0.739 / 0.345 / 4.407 | +0.354 |
| Applied result to observed completion | 0.310 / 0.134 / 2.414 | 0.310 / 0.134 / 2.512 | 0.465 / 0.133 / 3.990 | +0.000 |
| Storage setup / queue | 0.158 / 0.048 / 1.521 | 0.133 / 0.049 / 1.396 | 0.599 / 0.113 / 5.265 | -0.025 |
| Leader synchronous log persistence | 1.560 / 1.127 / 5.242 | 1.914 / 1.311 / 6.418 | 0.586 / 0.319 / 2.992 | +0.354 |
| First send to first successful ACK | 7.456 / 6.301 / 22.360 | 8.883 / 7.805 / 40.191 | 2.548 / 1.475 / 14.848 | +1.427 |
| Accepted to commit dispatch | 24.728 / 20.902 / 78.744 | 29.222 / 25.889 / 78.938 | 2.788 / 1.665 / 15.747 | +4.494 |
| Commit storage queue | 0.185 / 0.038 / 1.993 | 0.150 / 0.039 / 1.720 | N/A | -0.035 |
| Commit metadata persistence | 1.382 / 0.885 / 5.196 | 1.464 / 0.925 / 5.450 | N/A | +0.082 |
| Commit dispatch to business Apply | 44.092 / 42.011 / 107.041 | 31.623 / 26.163 / 95.516 | 46.561 / 41.690 / 116.630 | -12.469 |

Rows 1–5 partition the whole request; 2=9+12. Other intervals overlap. Fixed-inflight, growing-history hosted diagnostics do not establish fixed-arrival latency or formal capacity.

![12 stages](phase-b-stages.en.svg)

## Per-sample distributions

| Round / position | Runtime | Requests | TPS | Mean / P50 / P99 ms |
|---|---|---|---|---|
| 1 / 1 | BASELINE | 9386 | 935.625 | 68.078 / 69.206 / 121.340 |
| 1 / 2 | CANDIDATE | 10772 | 1068.032 | 59.460 / 56.701 / 104.928 |
| 1 / 3 | JRAFT | 11748 | 1164.831 | 54.386 / 47.206 / 121.776 |
| 1 / 4 | JRAFT | 13420 | 1333.652 | 47.492 / 42.957 / 107.536 |
| 1 / 5 | CANDIDATE | 10220 | 941.368 | 64.127 / 61.761 / 115.272 |
| 1 / 6 | BASELINE | 8712 | 843.373 | 75.223 / 66.734 / 213.389 |
| 2 / 1 | BASELINE | 9223 | 844.070 | 74.924 / 67.933 / 176.871 |
| 2 / 2 | CANDIDATE | 9968 | 991.280 | 64.112 / 60.051 / 124.982 |
| 2 / 3 | JRAFT | 12311 | 1220.283 | 51.873 / 52.628 / 102.848 |
| 2 / 4 | JRAFT | 12424 | 1231.346 | 51.460 / 43.733 / 136.768 |
| 2 / 5 | CANDIDATE | 9777 | 953.610 | 66.779 / 59.886 / 143.707 |
| 2 / 6 | BASELINE | 9354 | 931.244 | 68.306 / 67.328 / 115.041 |
| 3 / 1 | BASELINE | 9131 | 909.805 | 70.010 / 68.937 / 155.193 |
| 3 / 2 | CANDIDATE | 9470 | 938.889 | 67.664 / 65.420 / 134.251 |
| 3 / 3 | JRAFT | 12118 | 1203.488 | 52.651 / 48.176 / 117.368 |
| 3 / 4 | JRAFT | 13288 | 1314.636 | 48.028 / 42.160 / 115.773 |
| 3 / 5 | CANDIDATE | 10078 | 1002.724 | 63.431 / 60.512 / 118.347 |
| 3 / 6 | BASELINE | 9184 | 914.281 | 69.615 / 67.613 / 152.624 |

## Between-sample dispersion

| Runtime | Mean min–max / CV | P99 min–max / CV | TPS min–max |
|---|---|---|---|
| BASELINE | 68.078–75.223 / 4.54% | 115.041–213.389 / 23.36% | 843.373–935.625 / 4.68% |
| CANDIDATE | 59.460–67.664 / 4.49% | 104.928–143.707 / 11.24% | 938.889–1068.032 / 5.03% |
| JRAFT | 47.492–54.386 / 5.29% | 102.848–136.768 / 10.15% | 1164.831–1333.652 / 5.29% |

## Retrieval and task evidence

| Runtime | Logical reads | Segment calls | Inferred hit rate | Read wall mean ms | Storage monitor ≥1ms total ms | Apply tasks | Mean entries/task |
|---|---|---|---|---|---|---|---|
| BASELINE | 54990 | 54990 | 0.00% | 0.571731 | 19892.004 | 1021 | 53.859 |
| CANDIDATE | 60285 | 0 | 100.00% | 0.002152 | 18.012 | 1241 | 48.578 |

Read wall time measures individual operations; monitor totals are thresholded. Task queue residence is not per-request stage 12. Missing JRaft retrieval probes are not zero.

## Intersections with request wait windows

| Interval | BASELINE mean ms | CANDIDATE mean ms | JRAFT mean ms |
|---|---|---|---|
| acceptedToFirstSend | 17.257629 | 20.319870 | 0.211954 |
| afterCallbackOverlap | 42.278207 | 29.818076 | N/A |
| commitCallbackOverlap | 0.246330 | 0.190999 | N/A |
| commitIoOverlap | 1.381898 | 1.463842 | N/A |
| commitQueueOverlap | 0.185473 | 0.150007 | N/A |
| dispatchToCompute | 44.091907 | 31.622924 | 46.560670 |
| durableAndAckToCommitDispatch | 0.014643 | 0.019871 | N/A |
| leaderExecuteOverlap | 17.966692 | 27.686961 | N/A |
| leaderReadOverlap | 23.403655 | 0.067112 | N/A |
| previousBusinessOverlap | 17.753262 | 27.351971 | 43.984047 |
| uncovered | 2.721561 | 3.868852 | 2.576623 |

Intersections show concurrent work, not independent causal proof. An existing Apply task can precede the owner callback; commit categories are clipped by exact interval intersection.

## Provenance

- BASELINE: `d301fd779fdf8e6f6a351de2ec889f8811866240`; tree SHA256 `1bf0458dabf3db9276cfd1504a1e3c394b2e3e3bdc1699fa0e1550a2159ae899`
- CANDIDATE: `5e10100a9c2b6367a335f86463fd0597b774ee3b`; tree SHA256 `fdc2b432b5342561115fd3f28dedb7c88a233d88b107fea0154c402bcb886ef3`
- Common harness: `5e10100a9c2b6367a335f86463fd0597b774ee3b`

# Phase F: fixed-work matrix

[GitHub Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462)

Original / retained cache / JRaft, three rounds per cell; 108 normal-write samples and 12 separate storage-read samples.

Milliseconds. Pooled quantiles are recomputed from raw requests, never averaged. Probe-free results are not subtracted from diagnostic timing.

COMPARABLE_FIXED_WORK means work and accepted history meet this experiment contract, not identical persistence implementations or observation costs. HyperRaft native storage metrics remain enabled; JRaft retains native metrics=false with no equivalent force/queue counters. This observation overhead was not independently ablated.

![Matrix](phase-f-matrix.en.svg)

| Cell | Comparability | Original Mean / P50 / P99 | Cache Mean / P50 / P99 | JRaft Mean / P50 / P99 | Cache vs original Mean |
|---|---|---|---|---|---|
| inflight-1 | COMPARABLE_FIXED_WORK | 5.930 / 5.714 / 10.401 | 5.716 / 5.517 / 9.824 | 2.017 / 1.948 / 3.988 | -3.61% |
| inflight-16 | COMPARABLE_FIXED_WORK | 26.389 / 25.387 / 48.553 | 21.080 / 20.060 / 40.763 | 15.243 / 13.986 / 32.992 | -20.12% |
| inflight-64 | COMPARABLE_FIXED_WORK | 91.773 / 87.873 / 193.689 | 74.890 / 67.949 / 180.065 | 63.738 / 60.635 / 148.593 | -18.40% |
| inflight-128 | COMPARABLE_FIXED_WORK | 183.566 / 182.370 / 378.709 | 140.660 / 133.783 / 265.534 | 158.513 / 152.769 / 388.277 | -23.37% |
| payload-4096 | COMPARABLE_FIXED_WORK | 112.193 / 108.648 / 179.529 | 99.541 / 97.821 / 164.444 | 69.599 / 64.156 / 147.372 | -11.28% |
| payload-32768 | COMPARABLE_FIXED_WORK | 490.362 / 463.658 / 1047.459 | 506.321 / 488.546 / 909.358 | 84.317 / 77.228 / 145.171 | +3.25% |
| append-1 | COMPARABLE_FIXED_WORK | 128.249 / 122.810 / 212.758 | 122.904 / 117.252 / 204.838 | 69.008 / 68.221 / 164.535 | -4.17% |
| groups-4 | COMPARABLE_FIXED_WORK | 71.967 / 64.237 / 200.770 | 65.926 / 58.846 / 182.447 | 43.419 / 33.861 / 162.118 | -8.39% |
| history-4096 | COMPARABLE_FIXED_WORK | 137.918 / 138.709 / 201.415 | 124.220 / 114.820 / 259.227 | 102.179 / 99.386 / 161.134 | -9.93% |
| arrival-250 | COMPARABLE_FIXED_WORK | 12.641 / 11.452 / 28.385 | 11.441 / 10.296 / 23.959 | 1.806 / 1.604 / 5.434 | -9.49% |
| arrival-1500 | NOT_COMPARABLE_ACCEPTED_HISTORY | 174.036 / 173.801 / 295.208 | 142.662 / 133.845 / 285.793 | 133.279 / 130.668 / 257.757 | NOT_COMPARABLE |
| arrival-5000 | NOT_COMPARABLE_ACCEPTED_HISTORY | 139.252 / 124.091 / 295.585 | 106.961 / 89.054 / 287.909 | 112.820 / 115.472 / 201.587 | NOT_COMPARABLE |

## All quantiles, throughput and dispersion

| Cell | Runtime | Mean / P50 / P95 / P99 / P99.9 / Max ms | TPS min–max | Sample mean min–max / CV | Drops |
|---|---|---|---|---|---|
| inflight-1 | BASELINE | 5.930 / 5.714 / 8.450 / 10.401 / 14.055 / 22.342 | 168.0–169.6 | 5.894–5.949 / 0.53% | 0 |
| inflight-1 | CANDIDATE | 5.716 / 5.517 / 8.038 / 9.824 / 12.113 / 24.232 | 173.5–176.7 | 5.657–5.761 / 0.94% | 0 |
| inflight-1 | JRAFT | 2.017 / 1.948 / 2.962 / 3.988 / 9.733 / 18.782 | 466.3–480.6 | 1.985–2.049 / 1.58% | 0 |
| inflight-16 | BASELINE | 26.389 / 25.387 / 41.335 / 48.553 / 62.067 / 70.291 | 593.0–622.3 | 25.647–26.937 / 2.53% | 0 |
| inflight-16 | CANDIDATE | 21.080 / 20.060 / 33.560 / 40.763 / 50.139 / 56.392 | 750.2–763.6 | 20.872–21.275 / 0.96% | 0 |
| inflight-16 | JRAFT | 15.243 / 13.986 / 25.830 / 32.992 / 40.938 / 47.330 | 921.4–1096.2 | 14.002–16.682 / 8.86% | 0 |
| inflight-64 | BASELINE | 91.773 / 87.873 / 155.979 / 193.689 / 224.363 / 231.190 | 672.2–727.4 | 87.609–94.676 / 4.03% | 0 |
| inflight-64 | CANDIDATE | 74.890 / 67.949 / 147.409 / 180.065 / 229.092 / 232.639 | 819.9–883.9 | 71.763–77.404 / 3.83% | 0 |
| inflight-64 | JRAFT | 63.738 / 60.635 / 127.954 / 148.593 / 171.946 / 177.023 | 919.9–1152.7 | 54.243–68.536 / 12.90% | 0 |
| inflight-128 | BASELINE | 183.566 / 182.370 / 318.982 / 378.709 / 424.945 / 435.101 | 642.8–786.8 | 160.558–197.627 / 10.94% | 0 |
| inflight-128 | CANDIDATE | 140.660 / 133.783 / 242.270 / 265.534 / 290.552 / 293.757 | 848.5–1004.0 | 125.603–149.052 / 9.29% | 0 |
| inflight-128 | JRAFT | 158.513 / 152.769 / 260.014 / 388.277 / 421.219 / 424.186 | 738.5–935.6 | 135.335–171.900 / 12.71% | 0 |
| payload-4096 | BASELINE | 112.193 / 108.648 / 153.987 / 179.529 / 198.026 / 202.864 | 560.5–575.0 | 110.435–113.650 / 1.45% | 0 |
| payload-4096 | CANDIDATE | 99.541 / 97.821 / 136.679 / 164.444 / 189.650 / 199.371 | 593.8–666.4 | 95.194–106.913 / 6.45% | 0 |
| payload-4096 | JRAFT | 69.599 / 64.156 / 128.086 / 147.372 / 176.018 / 180.052 | 863.0–935.0 | 67.354–72.921 / 4.22% | 0 |
| payload-32768 | BASELINE | 490.362 / 463.658 / 672.435 / 1047.459 / 1139.750 / 1207.731 | 123.2–135.4 | 469.404–516.213 / 4.85% | 0 |
| payload-32768 | CANDIDATE | 506.321 / 488.546 / 639.469 / 909.358 / 1248.149 / 1252.024 | 122.4–131.4 | 484.390–519.788 / 3.78% | 0 |
| payload-32768 | JRAFT | 84.317 / 77.228 / 130.861 / 145.171 / 155.595 / 170.948 | 712.1–813.5 | 77.557–88.757 / 7.06% | 0 |
| append-1 | BASELINE | 128.249 / 122.810 / 188.253 / 212.758 / 264.236 / 272.715 | 493.9–502.5 | 126.891–129.147 / 0.93% | 0 |
| append-1 | CANDIDATE | 122.904 / 117.252 / 184.330 / 204.838 / 235.525 / 269.610 | 509.6–525.4 | 121.358–125.064 / 1.57% | 0 |
| append-1 | JRAFT | 69.008 / 68.221 / 120.258 / 164.535 / 209.885 / 217.892 | 866.4–1014.1 | 62.249–73.166 / 8.56% | 0 |
| groups-4 | BASELINE | 71.967 / 64.237 / 139.502 / 200.770 / 299.959 / 337.298 | 843.4–966.5 | 66.015–75.668 / 7.23% | 0 |
| groups-4 | CANDIDATE | 65.926 / 58.846 / 130.381 / 182.447 / 257.091 / 317.297 | 949.4–1004.1 | 63.468–67.180 / 3.23% | 0 |
| groups-4 | JRAFT | 43.419 / 33.861 / 110.588 / 162.118 / 215.576 / 240.695 | 1364.1–1422.7 | 42.646–44.852 / 2.86% | 0 |
| history-4096 | BASELINE | 137.918 / 138.709 / 187.193 / 201.415 / 218.199 / 226.124 | 443.8–480.2 | 132.893–143.621 / 3.91% | 0 |
| history-4096 | CANDIDATE | 124.220 / 114.820 / 225.241 / 259.227 / 276.751 / 283.491 | 478.2–538.4 | 117.790–132.824 / 6.24% | 0 |
| history-4096 | JRAFT | 102.179 / 99.386 / 146.130 / 161.134 / 178.872 / 192.670 | 608.1–634.7 | 99.936–104.484 / 2.23% | 0 |
| arrival-250 | BASELINE | 12.641 / 11.452 / 21.419 / 28.385 / 45.778 / 68.172 | 249.8–249.9 | 12.405–13.059 / 2.87% | 0 |
| arrival-250 | CANDIDATE | 11.441 / 10.296 / 18.415 / 23.959 / 41.562 / 51.066 | 249.7–249.9 | 10.922–11.851 / 4.15% | 0 |
| arrival-250 | JRAFT | 1.806 / 1.604 / 3.114 / 5.434 / 12.181 / 20.294 | 250.0–250.0 | 1.789–1.835 / 1.38% | 0 |
| arrival-1500 | BASELINE | 174.036 / 173.801 / 260.953 / 295.208 / 323.390 / 329.278 | 699.6–725.2 | 171.658–178.205 / 2.06% | 12625 |
| arrival-1500 | CANDIDATE | 142.662 / 133.845 / 235.098 / 285.793 / 306.059 / 312.399 | 849.3–855.2 | 141.234–143.501 / 0.88% | 10176 |
| arrival-1500 | JRAFT | 133.279 / 130.668 / 223.583 / 257.757 / 263.959 / 268.647 | 851.6–948.6 | 127.316–143.440 / 6.47% | 9418 |
| arrival-5000 | BASELINE | 139.252 / 124.091 / 259.502 / 295.585 / 307.962 / 309.787 | 845.5–907.6 | 136.151–145.821 / 3.99% | 19939 |
| arrival-5000 | CANDIDATE | 106.961 / 89.054 / 189.383 / 287.909 / 301.351 / 305.279 | 1064.2–1265.8 | 96.072–113.820 / 9.28% | 18531 |
| arrival-5000 | JRAFT | 112.820 / 115.472 / 182.206 / 201.587 / 207.902 / 208.863 | 981.2–1150.5 | 106.827–125.914 / 9.52% | 18969 |

## Fixed arrivals: latency from intended send time

| Cell | Runtime | Scheduled → result Mean / P50 / P99 ms | Issue → result Mean / P50 / P99 ms | Drops |
|---|---|---|---|---|
| arrival-250 | BASELINE | 12.808 / 11.574 / 29.366 | 12.641 / 11.452 / 28.385 | 0 |
| arrival-250 | CANDIDATE | 11.577 / 10.402 / 24.775 | 11.441 / 10.296 / 23.959 | 0 |
| arrival-250 | JRAFT | 1.892 / 1.667 / 6.089 | 1.806 / 1.604 / 5.434 | 0 |
| arrival-1500 | BASELINE | 174.371 / 174.178 / 295.443 | 174.036 / 173.801 / 295.208 | 12625 |
| arrival-1500 | CANDIDATE | 143.007 / 133.999 / 285.979 | 142.662 / 133.845 / 285.793 | 10176 |
| arrival-1500 | JRAFT | 133.945 / 131.344 / 258.434 | 133.279 / 130.668 / 257.757 | 9418 |
| arrival-5000 | BASELINE | 139.899 / 124.748 / 295.701 | 139.252 / 124.091 / 295.585 | 19939 |
| arrival-5000 | CANDIDATE | 107.801 / 90.293 / 288.341 | 106.961 / 89.054 / 287.909 | 18531 |
| arrival-5000 | JRAFT | 113.995 / 116.499 / 201.769 | 112.820 / 115.472 / 201.587 | 18969 |

DRIVER_DROP means the bounded driver was full before issuing a business request; it is not a server rejection. Every intention is retained. Different accepted histories forbid latency ranking. 5,000/s is a short burst, not steady capacity; receipt/outbox history continues growing.

## Resources: whole-JVM measurement brackets

| Cell | Runtime | CPU ms / success | Java allocation KiB / success | GC ms (3 samples) | Linux read bytes / success | Linux write bytes / success | Driver pending max |
|---|---|---:|---:|---:|---:|---:|---:|
| inflight-1 | BASELINE | 8.928 | 771.194 | 117.000 | 0.000 | 39221.000 | 1.000 |
| inflight-1 | CANDIDATE | 8.462 | 768.113 | 114.000 | 0.000 | 39216.000 | 1.000 |
| inflight-1 | JRAFT | 3.915 | 719.844 | 184.000 | 0.000 | 12499.333 | 1.000 |
| inflight-16 | BASELINE | 3.069 | 711.540 | 177.000 | 0.000 | 7024.667 | 16.000 |
| inflight-16 | CANDIDATE | 2.447 | 704.844 | 169.000 | 0.000 | 5979.000 | 16.000 |
| inflight-16 | JRAFT | 1.938 | 663.104 | 159.000 | 0.000 | 4339.667 | 16.000 |
| inflight-64 | BASELINE | 2.726 | 709.961 | 209.000 | 0.000 | 5347.667 | 64.000 |
| inflight-64 | CANDIDATE | 2.247 | 670.729 | 187.000 | 0.000 | 4173.000 | 64.000 |
| inflight-64 | JRAFT | 1.979 | 651.619 | 170.000 | 0.000 | 3975.667 | 64.000 |
| inflight-128 | BASELINE | 2.747 | 709.356 | 186.000 | 0.000 | 4984.000 | 128.000 |
| inflight-128 | CANDIDATE | 2.129 | 659.597 | 175.000 | 0.000 | 3456.000 | 128.000 |
| inflight-128 | JRAFT | 2.445 | 705.956 | 149.000 | 0.000 | 4914.333 | 128.000 |
| payload-4096 | BASELINE | 3.290 | 955.873 | 124.000 | 0.000 | 35132.667 | 64.000 |
| payload-4096 | CANDIDATE | 2.946 | 846.794 | 158.000 | 0.000 | 34335.333 | 64.000 |
| payload-4096 | JRAFT | 2.129 | 728.136 | 161.000 | 0.000 | 15628.000 | 64.000 |
| payload-32768 | BASELINE | 12.684 | 8345.943 | 1826.000 | 0.000 | 183933.667 | 64.000 |
| payload-32768 | CANDIDATE | 13.184 | 7934.477 | 3008.000 | 0.000 | 179889.333 | 64.000 |
| payload-32768 | JRAFT | 2.601 | 1174.453 | 287.000 | 0.000 | 101881.000 | 64.000 |
| append-1 | BASELINE | 3.232 | 714.334 | 182.000 | 0.000 | 9658.667 | 64.000 |
| append-1 | CANDIDATE | 3.079 | 707.682 | 197.000 | 0.000 | 9576.000 | 64.000 |
| append-1 | JRAFT | 2.133 | 676.762 | 148.000 | 0.000 | 4167.333 | 64.000 |
| groups-4 | BASELINE | 2.091 | 714.527 | 515.000 | 0.000 | 6900.000 | 64.000 |
| groups-4 | CANDIDATE | 1.924 | 709.906 | 538.000 | 0.000 | 6844.000 | 64.000 |
| groups-4 | JRAFT | 1.388 | 706.539 | 763.000 | 0.000 | 5184.250 | 64.000 |
| history-4096 | BASELINE | 3.966 | 2083.187 | 240.000 | 0.000 | 9692.000 | 64.000 |
| history-4096 | CANDIDATE | 3.696 | 1915.311 | 257.000 | 0.000 | 7373.333 | 64.000 |
| history-4096 | JRAFT | 3.139 | 2052.053 | 340.000 | 0.000 | 7320.333 | 64.000 |
| arrival-250 | BASELINE | 6.189 | 739.456 | 196.000 | 0.000 | 21312.333 | 18.000 |
| arrival-250 | CANDIDATE | 6.103 | 736.477 | 158.000 | 0.000 | 21815.667 | 13.000 |
| arrival-250 | JRAFT | 4.669 | 720.511 | 194.000 | 0.000 | 12477.333 | 6.000 |
| arrival-1500 | BASELINE | 2.641 | 691.126 | 209.000 | 0.000 | 5130.710 | 128.000 |
| arrival-1500 | CANDIDATE | 2.234 | 790.046 | 203.000 | 0.000 | 4198.116 | 128.000 |
| arrival-1500 | JRAFT | 2.148 | 801.636 | 206.000 | 0.000 | 5080.953 | 128.000 |
| arrival-5000 | BASELINE | 2.167 | 280.395 | 155.000 | 0.000 | 3388.453 | 128.000 |
| arrival-5000 | CANDIDATE | 1.704 | 309.029 | 124.000 | 0.000 | 2638.515 | 128.000 |
| arrival-5000 | JRAFT | 1.796 | 324.804 | 81.000 | 0.000 | 3133.181 | 128.000 |

CPU includes three replicas, native threads and the driver. Allocation counts Java heap only, excluding native RocksDB allocations. Linux physical I/O is not logical log-read count; zero read bytes can reflect page-cache hits. Aggregate GC time does not prove causation for a P99 request. Raw before/after counters and non-atomic Prometheus scrapes are retained.

GNU time CPU, maximum RSS and context switches cover the entire JVM lifecycle, including warmup/startup/verification; per-sample lifecycle.txt files preserve them, not as measured-window values. Lock/queue details come from the separate diagnostic; probes are absent from this matrix.

## Separate storage reads: cache cold / warm

| Round / position | Runtime | Cold Mean / P50 / P99 ms | Warm Mean / P50 / P99 ms | Cold / warm segment calls |
|---|---|---|---|---|
| 1 / 1 | BASELINE | 0.378 / 0.112 / 2.322 | 0.030 / 0.014 / 0.149 | 128 / 8192 |
| 1 / 2 | CANDIDATE | 0.364 / 0.107 / 2.383 | 0.001 / 0.000 / 0.001 | 128 / 0 |
| 1 / 3 | CANDIDATE | 0.375 / 0.124 / 3.606 | 0.000 / 0.000 / 0.001 | 128 / 0 |
| 1 / 4 | BASELINE | 0.385 / 0.126 / 3.143 | 0.029 / 0.014 / 0.105 | 128 / 8192 |
| 2 / 1 | BASELINE | 0.427 / 0.110 / 3.173 | 0.026 / 0.014 / 0.089 | 128 / 8192 |
| 2 / 2 | CANDIDATE | 0.443 / 0.120 / 3.524 | 0.001 / 0.000 / 0.002 | 128 / 0 |
| 2 / 3 | CANDIDATE | 0.376 / 0.125 / 2.621 | 0.001 / 0.000 / 0.001 | 128 / 0 |
| 2 / 4 | BASELINE | 0.405 / 0.127 / 3.254 | 0.028 / 0.015 / 0.100 | 128 / 8192 |
| 3 / 1 | BASELINE | 0.402 / 0.123 / 2.887 | 0.024 / 0.015 / 0.112 | 128 / 8192 |
| 3 / 2 | CANDIDATE | 0.304 / 0.129 / 2.367 | 0.001 / 0.000 / 0.001 | 128 / 0 |
| 3 / 3 | CANDIDATE | 0.394 / 0.099 / 3.077 | 0.000 / 0.000 / 0.001 | 128 / 0 |
| 3 / 4 | BASELINE | 0.264 / 0.124 / 0.833 | 0.031 / 0.015 / 0.128 | 128 / 8192 |

Each sample reopens the same 128 durable entries, reads them once and then performs 8,192 repeated reads. Only the derived cache is cold; OS pages are not evicted. JVM warmup also differs between phases, so the entire time gap is not solely a cache effect. JRaft equivalent: N/A; file-read speed is not consensus TPS.

## Per sample

| Cell / round / position | Runtime | Success / drops | Mean / P50 / P99 ms | TPS |
|---|---|---|---|---|
| inflight-1 / 1 / 1 | BASELINE | 4096 / 0 | 5.949 / 5.730 / 10.428 | 168.02 |
| inflight-1 / 1 / 2 | CANDIDATE | 4096 / 0 | 5.730 / 5.549 / 9.918 | 174.42 |
| inflight-1 / 1 / 3 | JRAFT | 4096 / 0 | 2.016 / 1.935 / 3.981 | 474.27 |
| inflight-1 / 2 / 1 | CANDIDATE | 4096 / 0 | 5.657 / 5.368 / 9.731 | 176.70 |
| inflight-1 / 2 / 2 | JRAFT | 4096 / 0 | 2.049 / 1.971 / 4.363 | 466.28 |
| inflight-1 / 2 / 3 | BASELINE | 4096 / 0 | 5.894 / 5.686 / 9.941 | 169.60 |
| inflight-1 / 3 / 1 | JRAFT | 4096 / 0 | 1.985 / 1.935 / 3.613 | 480.57 |
| inflight-1 / 3 / 2 | BASELINE | 4096 / 0 | 5.948 / 5.729 / 10.520 | 168.06 |
| inflight-1 / 3 / 3 | CANDIDATE | 4096 / 0 | 5.761 / 5.600 / 9.809 | 173.51 |
| inflight-16 / 1 / 1 | BASELINE | 4096 / 0 | 25.647 / 24.761 / 45.302 | 622.32 |
| inflight-16 / 1 / 2 | CANDIDATE | 4096 / 0 | 20.872 / 19.734 / 39.267 | 763.55 |
| inflight-16 / 1 / 3 | JRAFT | 4096 / 0 | 16.682 / 16.378 / 31.135 | 921.37 |
| inflight-16 / 2 / 1 | CANDIDATE | 4096 / 0 | 21.094 / 20.192 / 42.009 | 756.73 |
| inflight-16 / 2 / 2 | JRAFT | 4096 / 0 | 14.002 / 12.467 / 35.544 | 1096.24 |
| inflight-16 / 2 / 3 | BASELINE | 4096 / 0 | 26.583 / 25.758 / 48.612 | 600.47 |
| inflight-16 / 3 / 1 | JRAFT | 4096 / 0 | 15.046 / 13.794 / 31.672 | 1023.40 |
| inflight-16 / 3 / 2 | BASELINE | 4096 / 0 | 26.937 / 25.848 / 51.808 | 592.96 |
| inflight-16 / 3 / 3 | CANDIDATE | 4096 / 0 | 21.275 / 20.215 / 42.392 | 750.22 |
| inflight-64 / 1 / 1 | BASELINE | 4096 / 0 | 87.609 / 87.872 / 155.207 | 727.44 |
| inflight-64 / 1 / 2 | CANDIDATE | 4096 / 0 | 71.763 / 66.352 / 169.756 | 883.91 |
| inflight-64 / 1 / 3 | JRAFT | 4096 / 0 | 68.434 / 63.700 / 168.463 | 923.77 |
| inflight-64 / 2 / 1 | CANDIDATE | 4096 / 0 | 75.503 / 70.350 / 219.719 | 841.50 |
| inflight-64 / 2 / 2 | JRAFT | 4096 / 0 | 54.243 / 45.457 / 138.508 | 1152.68 |
| inflight-64 / 2 / 3 | BASELINE | 4096 / 0 | 94.676 / 87.357 / 213.622 | 672.21 |
| inflight-64 / 3 / 1 | JRAFT | 4096 / 0 | 68.536 / 68.769 / 146.647 | 919.94 |
| inflight-64 / 3 / 2 | BASELINE | 4096 / 0 | 93.036 / 88.279 / 195.104 | 684.11 |
| inflight-64 / 3 / 3 | CANDIDATE | 4096 / 0 | 77.404 / 65.671 / 172.282 | 819.93 |
| inflight-128 / 1 / 1 | BASELINE | 4096 / 0 | 160.558 / 160.257 / 314.900 | 786.82 |
| inflight-128 / 1 / 2 | CANDIDATE | 4096 / 0 | 147.325 / 145.107 / 277.216 | 855.77 |
| inflight-128 / 1 / 3 | JRAFT | 4096 / 0 | 135.335 / 141.842 / 252.671 | 935.63 |
| inflight-128 / 2 / 1 | CANDIDATE | 4096 / 0 | 149.052 / 144.898 / 264.717 | 848.51 |
| inflight-128 / 2 / 2 | JRAFT | 4096 / 0 | 171.900 / 166.633 / 282.537 | 738.55 |
| inflight-128 / 2 / 3 | BASELINE | 4096 / 0 | 192.513 / 193.273 / 408.805 | 659.38 |
| inflight-128 / 3 / 1 | JRAFT | 4096 / 0 | 168.303 / 154.733 / 415.489 | 754.29 |
| inflight-128 / 3 / 2 | BASELINE | 4096 / 0 | 197.627 / 196.324 / 381.662 | 642.80 |
| inflight-128 / 3 / 3 | CANDIDATE | 4096 / 0 | 125.603 / 113.683 / 250.790 | 1003.98 |
| payload-4096 / 1 / 1 | BASELINE | 4096 / 0 | 112.493 / 107.930 / 178.931 | 565.60 |
| payload-4096 / 1 / 2 | CANDIDATE | 4096 / 0 | 96.517 / 96.096 / 135.184 | 657.00 |
| payload-4096 / 1 / 3 | JRAFT | 4096 / 0 | 67.354 / 53.828 / 167.737 | 935.04 |
| payload-4096 / 2 / 1 | CANDIDATE | 4096 / 0 | 106.913 / 106.906 / 176.075 | 593.85 |
| payload-4096 / 2 / 2 | JRAFT | 4096 / 0 | 68.522 / 66.856 / 112.902 | 922.55 |
| payload-4096 / 2 / 3 | BASELINE | 4096 / 0 | 110.435 / 108.367 / 181.370 | 575.05 |
| payload-4096 / 3 / 1 | JRAFT | 4096 / 0 | 72.921 / 68.873 / 145.271 | 863.00 |
| payload-4096 / 3 / 2 | BASELINE | 4096 / 0 | 113.650 / 109.810 / 178.811 | 560.49 |
| payload-4096 / 3 / 3 | CANDIDATE | 4096 / 0 | 95.194 / 92.073 / 160.695 | 666.45 |
| payload-32768 / 1 / 1 | BASELINE | 4096 / 0 | 469.404 / 455.826 / 781.560 | 135.44 |
| payload-32768 / 1 / 2 | CANDIDATE | 4096 / 0 | 514.784 / 498.294 / 739.865 | 123.59 |
| payload-32768 / 1 / 3 | JRAFT | 4096 / 0 | 77.557 / 71.928 / 145.396 | 813.54 |
| payload-32768 / 2 / 1 | CANDIDATE | 4096 / 0 | 519.788 / 499.331 / 1242.364 | 122.43 |
| payload-32768 / 2 / 2 | JRAFT | 4096 / 0 | 86.638 / 80.770 / 146.921 | 729.44 |
| payload-32768 / 2 / 3 | BASELINE | 4096 / 0 | 516.213 / 470.526 / 1126.181 | 123.24 |
| payload-32768 / 3 / 1 | JRAFT | 4096 / 0 | 88.757 / 81.237 / 142.245 | 712.13 |
| payload-32768 / 3 / 2 | BASELINE | 4096 / 0 | 485.470 / 462.535 / 992.914 | 131.06 |
| payload-32768 / 3 / 3 | CANDIDATE | 4096 / 0 | 484.390 / 468.313 / 857.042 | 131.42 |
| append-1 / 1 / 1 | BASELINE | 4096 / 0 | 129.147 / 123.293 / 205.586 | 493.91 |
| append-1 / 1 / 2 | CANDIDATE | 4096 / 0 | 125.064 / 117.605 / 203.800 | 509.65 |
| append-1 / 1 / 3 | JRAFT | 4096 / 0 | 62.249 / 60.812 / 123.919 | 1014.06 |
| append-1 / 2 / 1 | CANDIDATE | 4096 / 0 | 122.291 / 117.818 / 204.019 | 520.61 |
| append-1 / 2 / 2 | JRAFT | 4096 / 0 | 73.166 / 70.322 / 202.458 | 866.39 |
| append-1 / 2 / 3 | BASELINE | 4096 / 0 | 126.891 / 122.003 / 209.600 | 502.54 |
| append-1 / 3 / 1 | JRAFT | 4096 / 0 | 71.607 / 72.285 / 138.389 | 882.48 |
| append-1 / 3 / 2 | BASELINE | 4096 / 0 | 128.710 / 123.214 / 222.331 | 495.93 |
| append-1 / 3 / 3 | CANDIDATE | 4096 / 0 | 121.358 / 116.778 / 231.755 | 525.43 |
| groups-4 / 1 / 1 | BASELINE | 16384 / 0 | 74.217 / 69.104 / 187.476 | 860.19 |
| groups-4 / 1 / 2 | CANDIDATE | 16384 / 0 | 63.468 / 56.491 / 178.520 | 1004.11 |
| groups-4 / 1 / 3 | JRAFT | 16384 / 0 | 44.852 / 35.571 / 151.194 | 1364.07 |
| groups-4 / 2 / 1 | CANDIDATE | 16384 / 0 | 67.131 / 57.948 / 198.353 | 949.45 |
| groups-4 / 2 / 2 | JRAFT | 16384 / 0 | 42.759 / 32.343 / 179.202 | 1422.68 |
| groups-4 / 2 / 3 | BASELINE | 16384 / 0 | 66.015 / 61.063 / 141.565 | 966.46 |
| groups-4 / 3 / 1 | JRAFT | 16384 / 0 | 42.646 / 33.818 / 160.815 | 1422.15 |
| groups-4 / 3 / 2 | BASELINE | 16384 / 0 | 75.668 / 63.997 / 241.869 | 843.45 |
| groups-4 / 3 / 3 | CANDIDATE | 16384 / 0 | 67.180 / 62.600 / 165.846 | 949.37 |
| history-4096 / 1 / 1 | BASELINE | 4096 / 0 | 132.893 / 133.967 / 189.117 | 480.22 |
| history-4096 / 1 / 2 | CANDIDATE | 4096 / 0 | 117.790 / 107.486 / 259.995 | 538.35 |
| history-4096 / 1 / 3 | JRAFT | 4096 / 0 | 99.936 / 95.430 / 170.183 | 634.73 |
| history-4096 / 2 / 1 | CANDIDATE | 4096 / 0 | 122.045 / 114.262 / 246.954 | 522.36 |
| history-4096 / 2 / 2 | JRAFT | 4096 / 0 | 102.116 / 95.116 / 159.580 | 619.58 |
| history-4096 / 2 / 3 | BASELINE | 4096 / 0 | 143.621 / 143.469 / 211.502 | 443.80 |
| history-4096 / 3 / 1 | JRAFT | 4096 / 0 | 104.484 / 104.962 / 149.587 | 608.08 |
| history-4096 / 3 / 2 | BASELINE | 4096 / 0 | 137.240 / 140.976 / 198.849 | 464.23 |
| history-4096 / 3 / 3 | CANDIDATE | 4096 / 0 | 132.824 / 125.389 / 260.295 | 478.21 |
| arrival-250 / 1 / 1 | BASELINE | 4096 / 0 | 12.460 / 11.369 / 28.705 | 249.88 |
| arrival-250 / 1 / 2 | CANDIDATE | 4096 / 0 | 11.851 / 10.884 / 24.153 | 249.75 |
| arrival-250 / 1 / 3 | JRAFT | 4096 / 0 | 1.789 / 1.575 / 5.621 | 250.03 |
| arrival-250 / 2 / 1 | CANDIDATE | 4096 / 0 | 11.551 / 10.306 / 26.005 | 249.91 |
| arrival-250 / 2 / 2 | JRAFT | 4096 / 0 | 1.835 / 1.594 / 5.577 | 250.02 |
| arrival-250 / 2 / 3 | BASELINE | 4096 / 0 | 13.059 / 11.834 / 28.763 | 249.76 |
| arrival-250 / 3 / 1 | JRAFT | 4096 / 0 | 1.794 / 1.657 / 5.044 | 250.03 |
| arrival-250 / 3 / 2 | BASELINE | 4096 / 0 | 12.405 / 11.195 / 27.621 | 249.85 |
| arrival-250 / 3 / 3 | CANDIDATE | 4096 / 0 | 10.922 / 9.837 / 21.770 | 249.90 |
| arrival-1500 / 1 / 1 | BASELINE | 3882 / 4310 | 178.205 / 181.836 / 293.090 | 699.60 |
| arrival-1500 / 1 / 2 | CANDIDATE | 4707 / 3485 | 143.501 / 139.349 / 280.121 | 849.28 |
| arrival-1500 / 1 / 3 | JRAFT | 5298 / 2894 | 127.316 / 123.834 / 259.075 | 948.57 |
| arrival-1500 / 2 / 1 | CANDIDATE | 4828 / 3364 | 143.282 / 135.927 / 284.646 | 849.73 |
| arrival-1500 / 2 / 2 | JRAFT | 4771 / 3421 | 143.440 / 140.593 / 253.456 | 851.57 |
| arrival-1500 / 2 / 3 | BASELINE | 4029 / 4163 | 172.403 / 170.654 / 318.371 | 719.10 |
| arrival-1500 / 3 / 1 | JRAFT | 5089 / 3103 | 129.961 / 123.253 / 259.216 | 919.09 |
| arrival-1500 / 3 / 2 | BASELINE | 4040 / 4152 | 171.658 / 172.843 / 267.677 | 725.20 |
| arrival-1500 / 3 / 3 | CANDIDATE | 4865 / 3327 | 141.234 / 128.210 / 291.042 | 855.18 |
| arrival-5000 / 1 / 1 | BASELINE | 1561 / 6631 | 136.214 / 121.261 / 295.083 | 907.55 |
| arrival-5000 / 1 / 2 | CANDIDATE | 2236 / 5956 | 96.072 / 82.191 / 173.554 | 1265.76 |
| arrival-5000 / 1 / 3 | JRAFT | 1682 / 6510 | 125.914 / 129.648 / 206.176 | 981.22 |
| arrival-5000 / 2 / 1 | CANDIDATE | 1920 / 6272 | 112.892 / 96.850 / 194.461 | 1064.20 |
| arrival-5000 / 2 / 2 | JRAFT | 1937 / 6255 | 107.600 / 110.187 / 193.160 | 1150.53 |
| arrival-5000 / 2 / 3 | BASELINE | 1599 / 6593 | 136.151 / 117.071 / 260.798 | 896.76 |
| arrival-5000 / 3 / 1 | JRAFT | 1988 / 6204 | 106.827 / 108.098 / 173.049 | 1145.88 |
| arrival-5000 / 3 / 2 | BASELINE | 1477 / 6715 | 145.821 / 135.036 / 299.742 | 845.51 |
| arrival-5000 / 3 / 3 | CANDIDATE | 1889 / 6303 | 113.820 / 92.199 / 294.902 | 1070.46 |

Only three same-host samples per cell; with 4,096 completions P99.9 represents roughly four tail observations. Ranges/CV describe dispersion, not independent cross-machine confidence intervals. A/B/C reports on different hardware cannot be spliced into an optimization curve.

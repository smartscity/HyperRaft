# Phase F: resource and durability observations

These are three-replica totals from non-atomic before/after scrapes, not Leader-only counters or exclusive per-request disk cost. After scrapes precede replica-history verification, so follower tail work may finish later. Force wall time includes software and scheduling; workers can overlap.

| Cell | Runtime | Force / success | DATA / META / DIR per success | Append entries / operation | Force mean ms | Storage queue mean ms | Append queue mean ms | Written bytes / success | Backpressure |
|---|---|---:|---|---:|---:|---:|---:|---:|---:|
| inflight-1 | BASELINE | 14.874 | 3.000 / 5.937 / 5.937 | 1.000 | 0.380 | 0.068 | 0.163 | 447.218 | 0 |
| inflight-1 | CANDIDATE | 14.872 | 3.000 / 5.936 / 5.936 | 1.000 | 0.385 | 0.062 | 0.162 | 447.175 | 0 |
| inflight-1 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| inflight-16 | BASELINE | 2.458 | 0.693 / 0.882 / 0.882 | 4.329 | 0.459 | 0.173 | 1.510 | 224.822 | 0 |
| inflight-16 | CANDIDATE | 2.068 | 0.576 / 0.746 / 0.746 | 5.210 | 0.476 | 0.134 | 1.380 | 218.839 | 0 |
| inflight-16 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| inflight-64 | BASELINE | 1.838 | 0.542 / 0.648 / 0.648 | 5.536 | 0.502 | 0.214 | 1.988 | 214.524 | 0 |
| inflight-64 | CANDIDATE | 1.401 | 0.417 / 0.492 / 0.492 | 7.203 | 0.608 | 0.173 | 2.014 | 207.667 | 0 |
| inflight-64 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| inflight-128 | BASELINE | 1.704 | 0.502 / 0.601 / 0.601 | 5.974 | 0.552 | 0.217 | 2.344 | 212.429 | 0 |
| inflight-128 | CANDIDATE | 1.131 | 0.339 / 0.396 / 0.396 | 8.842 | 0.704 | 0.168 | 2.639 | 203.420 | 0 |
| inflight-128 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| payload-4096 | BASELINE | 2.140 | 0.649 / 0.745 / 0.746 | 4.634 | 0.517 | 0.187 | 1.904 | 12419.803 | 0 |
| payload-4096 | CANDIDATE | 1.852 | 0.554 / 0.649 / 0.649 | 5.428 | 0.593 | 0.140 | 1.732 | 12415.549 | 0 |
| payload-4096 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| payload-32768 | BASELINE | 11.088 | 3.006 / 4.038 / 4.044 | 1.000 | 0.435 | 0.068 | 1.955 | 98580.793 | 0 |
| payload-32768 | CANDIDATE | 11.087 | 3.006 / 4.038 / 4.044 | 1.000 | 0.439 | 0.069 | 1.888 | 98580.775 | 0 |
| payload-32768 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| append-1 | BASELINE | 3.418 | 1.074 / 1.172 / 1.172 | 2.792 | 0.361 | 0.109 | 30.378 | 237.555 | 0 |
| append-1 | CANDIDATE | 3.386 | 1.070 / 1.158 / 1.158 | 2.804 | 0.366 | 0.088 | 39.872 | 236.947 | 0 |
| append-1 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| groups-4 | BASELINE | 2.427 | 0.666 / 0.880 / 0.880 | 4.502 | 0.682 | 2.787 | 5.117 | 224.742 | 0 |
| groups-4 | CANDIDATE | 2.406 | 0.664 / 0.871 / 0.871 | 4.516 | 0.702 | 2.429 | 4.510 | 224.308 | 0 |
| groups-4 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| history-4096 | BASELINE | 3.430 | 0.995 / 1.217 / 1.217 | 3.016 | 0.443 | 0.144 | 1.310 | 239.568 | 0 |
| history-4096 | CANDIDATE | 2.594 | 0.755 / 0.920 / 0.920 | 3.973 | 0.565 | 0.169 | 2.110 | 226.466 | 0 |
| history-4096 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| arrival-250 | BASELINE | 7.748 | 2.117 / 2.815 / 2.815 | 1.417 | 0.385 | 0.068 | 0.553 | 309.872 | 0 |
| arrival-250 | CANDIDATE | 7.928 | 2.167 / 2.881 / 2.881 | 1.385 | 0.384 | 0.061 | 0.503 | 312.754 | 0 |
| arrival-250 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| arrival-1500 | BASELINE | 1.758 | 0.522 / 0.618 / 0.618 | 5.745 | 0.489 | 0.209 | 1.864 | 213.178 | 0 |
| arrival-1500 | CANDIDATE | 1.397 | 0.421 / 0.488 / 0.488 | 7.122 | 0.584 | 0.165 | 2.223 | 207.477 | 0 |
| arrival-1500 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |
| arrival-5000 | BASELINE | 1.111 | 0.328 / 0.391 / 0.391 | 9.146 | 0.648 | 0.194 | 2.479 | 203.222 | 0 |
| arrival-5000 | CANDIDATE | 0.830 | 0.248 / 0.291 / 0.291 | 12.114 | 0.668 | 0.184 | 2.380 | 198.818 | 0 |
| arrival-5000 | JRAFT | N/A | N/A | N/A | N/A | N/A | N/A | N/A | N/A |

Measured-window GC, CPU and Java allocation are in the main matrix report. RSS, switches and CPU below cover the entire JVM lifecycle, including startup, separate warmup, verification and exit. Three-sample ranges cannot be attributed to a measured stage. JRaft internal force/batch counters are unavailable, not zero.

| Cell | Runtime | Max RSS MiB range | User CPU seconds range | System CPU seconds range | Voluntary switches range | Involuntary switches range |
|---|---|---:|---:|---:|---:|---:|
| inflight-1 | BASELINE | 959.79–967.91 | 34.66–36.07 | 18.99–19.70 | 1883438.00–2010007.00 | 279832.00–291724.00 |
| inflight-1 | CANDIDATE | 958.79–965.20 | 32.86–33.99 | 18.81–18.97 | 1879877.00–1905997.00 | 273328.00–279133.00 |
| inflight-1 | JRAFT | 934.20–937.53 | 18.22–19.03 | 3.78–3.81 | 220790.00–223967.00 | 60529.00–62655.00 |
| inflight-16 | BASELINE | 944.50–945.20 | 20.90–22.36 | 4.17–4.51 | 716318.00–855823.00 | 110857.00–118246.00 |
| inflight-16 | CANDIDATE | 939.90–945.95 | 18.30–19.79 | 3.68–3.85 | 662947.00–717111.00 | 95606.00–102002.00 |
| inflight-16 | JRAFT | 921.71–930.66 | 11.03–11.42 | 1.59–1.84 | 75206.00–86291.00 | 21910.00–26022.00 |
| inflight-64 | BASELINE | 942.69–950.15 | 20.10–22.46 | 3.66–3.76 | 663139.00–833173.00 | 100877.00–104210.00 |
| inflight-64 | CANDIDATE | 934.41–948.81 | 18.25–19.31 | 2.91–3.12 | 606455.00–654626.00 | 85060.00–87415.00 |
| inflight-64 | JRAFT | 924.62–927.31 | 10.94–11.70 | 1.62–1.82 | 67056.00–82042.00 | 19713.00–29343.00 |
| inflight-128 | BASELINE | 943.12–944.34 | 20.32–21.09 | 3.45–3.74 | 692361.00–741736.00 | 91902.00–106941.00 |
| inflight-128 | CANDIDATE | 939.75–945.54 | 18.66–20.44 | 2.94–3.08 | 604456.00–690649.00 | 82848.00–91716.00 |
| inflight-128 | JRAFT | 924.87–929.85 | 11.53–13.72 | 1.70–1.95 | 75889.00–101402.00 | 23400.00–35132.00 |
| payload-4096 | BASELINE | 1069.89–1080.04 | 22.48–23.18 | 4.96–5.18 | 784720.00–805523.00 | 125068.00–125904.00 |
| payload-4096 | CANDIDATE | 1079.25–1087.03 | 20.85–23.17 | 4.31–4.67 | 699601.00–831986.00 | 112266.00–123810.00 |
| payload-4096 | JRAFT | 982.74–988.82 | 11.95–12.13 | 1.80–1.92 | 67593.00–76785.00 | 24807.00–29520.00 |
| payload-32768 | BASELINE | 1573.49–1598.04 | 49.17–52.12 | 24.15–24.38 | 2290569.00–2368964.00 | 410670.00–423833.00 |
| payload-32768 | CANDIDATE | 1464.82–1599.71 | 48.61–56.03 | 23.43–23.97 | 2263790.00–2396672.00 | 400262.00–444762.00 |
| payload-32768 | JRAFT | 1465.53–1483.36 | 13.05–13.84 | 2.46–2.58 | 69074.00–80757.00 | 24004.00–28534.00 |
| append-1 | BASELINE | 939.49–945.38 | 21.81–22.77 | 4.81–5.29 | 838644.00–978124.00 | 112540.00–116112.00 |
| append-1 | CANDIDATE | 940.76–943.77 | 21.32–22.32 | 4.61–4.91 | 833204.00–882517.00 | 108680.00–114133.00 |
| append-1 | JRAFT | 909.52–929.94 | 11.32–12.39 | 1.58–1.74 | 72572.00–82927.00 | 21891.00–29656.00 |
| groups-4 | BASELINE | 973.55–985.13 | 41.82–44.11 | 8.77–10.51 | 1263514.00–1342403.00 | 247187.00–254091.00 |
| groups-4 | CANDIDATE | 975.73–979.79 | 40.91–41.62 | 8.12–8.65 | 1163918.00–1259509.00 | 220853.00–241612.00 |
| groups-4 | JRAFT | 1261.68–1284.07 | 27.50–28.10 | 4.85–4.93 | 202507.00–215122.00 | 29427.00–32665.00 |
| history-4096 | BASELINE | 952.78–959.90 | 33.20–34.84 | 5.85–6.33 | 1070802.00–1182503.00 | 205421.00–216202.00 |
| history-4096 | CANDIDATE | 955.38–959.27 | 32.75–32.98 | 4.31–4.50 | 1000674.00–1057567.00 | 184378.00–192846.00 |
| history-4096 | JRAFT | 936.61–941.40 | 22.68–23.83 | 2.51–2.75 | 159931.00–183842.00 | 53294.00–63602.00 |
| arrival-250 | BASELINE | 949.29–959.03 | 27.73–29.41 | 9.79–10.28 | 1274926.00–1365347.00 | 168604.00–173966.00 |
| arrival-250 | CANDIDATE | 952.57–954.67 | 26.54–28.07 | 9.78–10.22 | 1283899.00–1301650.00 | 157691.00–163855.00 |
| arrival-250 | JRAFT | 937.89–942.74 | 18.89–20.85 | 2.91–4.43 | 277230.00–277942.00 | 48790.00–50209.00 |
| arrival-1500 | BASELINE | 939.77–948.05 | 19.86–20.90 | 3.56–3.62 | 692208.00–747288.00 | 95599.00–97759.00 |
| arrival-1500 | CANDIDATE | 944.49–949.46 | 20.45–20.82 | 3.06–3.34 | 655140.00–741599.00 | 97295.00–101098.00 |
| arrival-1500 | JRAFT | 926.25–931.65 | 13.63–14.01 | 1.91–2.07 | 93880.00–95166.00 | 23425.00–26873.00 |
| arrival-5000 | BASELINE | 553.09–618.52 | 14.33–15.32 | 2.32–2.40 | 514091.00–625166.00 | 53359.00–55706.00 |
| arrival-5000 | CANDIDATE | 781.19–887.49 | 13.48–14.44 | 2.13–2.46 | 471995.00–603122.00 | 51832.00–52959.00 |
| arrival-5000 | JRAFT | 559.40–762.79 | 6.97–7.28 | 0.98–1.07 | 38970.00–42503.00 | 10367.00–11735.00 |

resource-details.json retains every sample and histogram bucket. Buckets support bounds, not fabricated raw P99 values. In overload cells with unequal accepted work, per-success resource ratios are descriptive and do not by themselves establish engine efficiency.

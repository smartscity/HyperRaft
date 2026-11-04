# Normal writes: measured review of five independent changes

[Actions run 41851409581](https://github.com/smartscity/HyperRaft/actions/runs/41851409581)

## Acceptance and interpretation of this run

**The experiment is validated; that does not mean every optimization met its performance objective. The final candidate improves its own old baseline but remains slower than JRaft with the same business model.**

| Probe-free cell | Old HyperRaft COPY Mean / P99 ms | Final HyperRaft SHARED Mean / P99 ms | JRaft SHARED Mean / P99 ms |
|---|---:|---:|---:|
| Empty history | 39.087 / 95.519 | 15.509 / 36.610 | 6.950 / 18.749 |
| 4,096 preloaded history entries | 58.797 / 112.520 | 12.433 / 37.013 | 4.187 / 14.645 |

The final candidate reduces Mean latency by 60.32% / 78.86% against its old baseline, including business-model changes. These are not exclusively Raft-core gains. Against JRaft SHARED, Mean remains 2.23 / 2.97 times and P99 1.95 / 2.53 times as high. This is a controlled hosted, same-JVM experiment, not a dedicated-hardware capacity result.

| Change | Assessment | Evidence and next verification |
|---|---|---|
| 1 Memory replication reads | Mechanism works; conditional overall benefit | Diagnostic stage 9 Mean drops 37.838→24.782 ms, while stage 12 grows 22.121→39.383 ms: some waiting moves. Probe-free history P99 rises 59.50%. Judge same-request 1+9+12 and E2E, not earlier commit alone. |
| 2 Shared immutable history | Clearest, consistent benefit in this run | HyperRaft Mean falls 53.29% / 77.70%, improving in all three rounds of both cells. Median Java allocation per success across rounds falls about 633→17 KiB and 1,934→16 KiB. JRaft also benefits; this is shared business-algorithm improvement. |
| 3 Early ACK | No general performance benefit established | Empty-history Mean rises 11.18%, P99 60.31%. DEFERRED is zero in all three default-window diagnostic rounds, so that scenario does not exercise the main target path. Use an early-ACK-triggering paired experiment and profile added cost; shorter ACK time alone is not E2E benefit. |
| 4 Multiple flights | Workload-dependent tradeoff | Window 8 improves empty-history Mean/P99 but increases history P99 by 62.80%. Window 4 lowers Mean in both cells but raises P99 against window 1. Keep the default at 1; this does not justify universally selecting 8. |
| 5 Continuation and inbox monitor | Unstable gains; history-tail regression | Empty-history Mean/P99 fall 2.69%/22.66%; history P99/P99.9 rise 41.56%/357.45%. Diagnostic admission Mean grows 4.365→5.040 ms. Separate continuation and monitor changes in the next paired experiment, retaining fairness and shutdown checks. Admission is not demonstrably solved. |

The final diagnostic gap versus JRaft is concentrated in **stage 9: +15.283 ms**, followed by **stage 1: +4.121 ms**. Stage 12 Mean is 2.546 ms better, but P99 is 16.227 ms worse. Computation/installation stages 3/4 are already slightly better, so further business computation tuning is not the first priority. Stages 7/8/10/11 belong to larger composite spans and must not be added again. The per-position table below supplies evidence, candidates and falsification checks.

Acceptance: 759 local standard tests, zero failures, four skipped, plus six explicit probes; 198 integration tests and all 153 gate mappings pass. Remote full gates, compatibility with four historical runtimes, 99 timed samples, raw revalidation and bilingual generation all pass. The downloaded ZIP matches GitHub's SHA-256. Local regeneration reproduced all five generated files byte for byte; this interpretation section was added after that check.

[Verification record](../../evidence/2026-11-04-five-changes/remote/verification.json) · [Preserved previous report](../2026-10-31-normal-write-optimization/final-report.en.md)

All conclusions use this run with matched work and initial history on one runner. Earlier reports are preserved. Design arguments do not substitute for measured outcomes.

Scope: 66 probe-free samples and 33 diagnostic samples. Three replicas and driver share one JVM on a hosted runner; this is not a dedicated capacity baseline. Interpret 2,048-request diagnostics separately from 4,096-request probe-free samples.

## Isolated changes: improvements and regressions

| Cell | Phase | Before → after | Mean Δ | P99 Δ | P99.9 Δ | Three round Mean Δ |
|---|---|---|---:|---:|---:|---|
| fixed-default | 1 | R0_COPY → R1_COPY | -9.57% | -2.34% | -6.58% | -26.35%, -1.04%, +1.36% |
| fixed-default | 2 | R1_COPY → R2_SHARED | -53.29% | -57.85% | -58.02% | -48.26%, -55.62%, -55.27% |
| fixed-default | 3 | R2_SHARED → R3_SHARED | +11.18% | +60.31% | +94.72% | +19.25%, +8.65%, +5.80% |
| fixed-default | 4 default | R3_SHARED → R4_W1 | -13.17% | -24.90% | -21.34% | -19.81%, -11.93%, -7.15% |
| fixed-default | 4 window 2 | R4_W1 → R4_W2 | -7.68% | +53.20% | +37.60% | -18.69%, -10.04%, +4.81% |
| fixed-default | 4 window 4 | R4_W1 → R4_W4 | -16.12% | +26.65% | +3.83% | -2.27%, -13.35%, -31.62% |
| fixed-default | 4 window 8 | R4_W1 → R4_W8 | -19.14% | -22.93% | -29.18% | -17.51%, -3.90%, -34.62% |
| fixed-default | 5 | R4_W1 → R5_W1 | -2.69% | -22.66% | -41.48% | -9.21%, +3.69%, -2.43% |
| fixed-default | J business | J_COPY → J_SHARED | -76.96% | -69.49% | -62.57% | -72.74%, -76.77%, -80.64% |
| fixed-history | 1 | R0_COPY → R1_COPY | -3.54% | +59.50% | +34.02% | -4.40%, -5.54%, -0.79% |
| fixed-history | 2 | R1_COPY → R2_SHARED | -77.70% | -80.59% | -83.17% | -76.72%, -77.20%, -79.09% |
| fixed-history | 3 | R2_SHARED → R3_SHARED | -4.90% | -19.94% | -29.01% | -3.94%, -12.36%, +1.27% |
| fixed-history | 4 default | R3_SHARED → R4_W1 | +2.91% | -6.26% | -1.22% | +8.41%, +21.61%, -18.40% |
| fixed-history | 4 window 2 | R4_W1 → R4_W2 | -18.17% | +28.30% | +34.59% | -37.09%, -6.62%, -6.73% |
| fixed-history | 4 window 4 | R4_W1 → R4_W4 | -20.48% | +9.65% | -6.00% | -31.72%, -22.52%, -2.58% |
| fixed-history | 4 window 8 | R4_W1 → R4_W8 | +1.90% | +62.80% | +62.62% | +12.97%, -1.04%, -9.53% |
| fixed-history | 5 | R4_W1 → R5_W1 | +0.44% | +41.56% | +357.45% | +13.19%, -16.73%, +4.43% |
| fixed-history | J business | J_COPY → J_SHARED | -92.32% | -86.87% | -80.01% | -90.87%, -92.87%, -93.24% |

Negative values mean lower latency. Inconsistent round directions or worse tails prevent a stable-win claim. Phase 2 and J business measure shared business gains, not Raft-core gains. Windows 2/4/8 are experiments; the default remains 1.

## Probe-free end-to-end results

| Cell | Variant | Mean ms | P50 ms | P99 ms | P99.9 ms |
|---|---|---:|---:|---:|---:|
| fixed-default | R0_COPY | 39.087 | 36.595 | 95.519 | 113.333 |
| fixed-default | R1_COPY | 35.344 | 31.587 | 93.287 | 105.873 |
| fixed-default | R2_SHARED | 16.509 | 14.843 | 39.320 | 44.444 |
| fixed-default | R3_SHARED | 18.356 | 14.434 | 63.035 | 86.543 |
| fixed-default | R4_W1 | 15.939 | 14.204 | 47.337 | 68.078 |
| fixed-default | R4_W2 | 14.715 | 11.769 | 72.522 | 93.679 |
| fixed-default | R4_W4 | 13.370 | 11.916 | 59.951 | 70.685 |
| fixed-default | R4_W8 | 12.888 | 11.716 | 36.484 | 48.211 |
| fixed-default | R5_W1 | 15.509 | 14.563 | 36.610 | 39.837 |
| fixed-default | J_COPY | 30.168 | 28.227 | 61.459 | 65.554 |
| fixed-default | J_SHARED | 6.950 | 6.106 | 18.749 | 24.538 |
| fixed-history | R0_COPY | 58.797 | 57.213 | 112.520 | 223.026 |
| fixed-history | R1_COPY | 56.718 | 53.577 | 179.470 | 298.896 |
| fixed-history | R2_SHARED | 12.649 | 11.488 | 34.840 | 50.308 |
| fixed-history | R3_SHARED | 12.029 | 10.840 | 27.893 | 35.714 |
| fixed-history | R4_W1 | 12.378 | 11.264 | 26.146 | 35.280 |
| fixed-history | R4_W2 | 10.130 | 8.526 | 33.546 | 47.483 |
| fixed-history | R4_W4 | 9.844 | 8.983 | 28.669 | 33.165 |
| fixed-history | R4_W8 | 12.614 | 10.314 | 42.566 | 57.373 |
| fixed-history | R5_W1 | 12.433 | 10.773 | 37.013 | 161.387 |
| fixed-history | J_COPY | 54.491 | 50.617 | 111.564 | 119.031 |
| fixed-history | J_SHARED | 4.187 | 3.723 | 14.645 | 23.790 |

## Final candidate versus same-run controls

- fixed-default, R5 versus R0_COPY: Mean -60.32%, P99 -61.67%.
- fixed-default, R5 versus J_SHARED: Mean +123.17%, P99 +95.27%.
- fixed-history, R5 versus R0_COPY: Mean -78.86%, P99 -67.11%.
- fixed-history, R5 versus J_SHARED: Mean +196.91%, P99 +152.74%.

R0 COPY → R5 SHARED includes both business-state and Raft changes and measures the combined effect. Use adjacent-stage pairs for core attribution and match SHARED when comparing engines.

| Runtime | Source commit |
|---|---|
| r0 | `52f3728277a8835bfac44ee1aaef85e066aec318` |
| r1 | `5d91d7f13597570138197539c136c3239c760407` |
| r3 | `db43e6472a4386808881ffdc2ea44e5adbec476f` |
| r4 | `3e4935c474a4343d1e8cd304d7bbd4e8ca5d9c09` |
| r5 | `dccd50191be7eab0bab8738cc63e41541409f86e` |

## Same-request joint metric (separate diagnostic samples)

| Variant | E2E Mean / P99 / P99.9 ms | 1+9+12 Mean / P99 / P99.9 ms |
|---|---:|---:|
| R0_COPY | 64.654 / 116.065 / 124.199 | 63.635 / 114.918 / 123.399 |
| R1_COPY | 70.363 / 144.912 / 155.914 | 69.005 / 143.233 / 154.684 |
| R2_SHARED | 32.538 / 98.642 / 130.189 | 31.876 / 98.193 / 128.997 |
| R3_SHARED | 32.907 / 102.502 / 123.719 | 32.125 / 101.722 / 122.571 |
| R4_W1 | 35.299 / 192.041 / 207.024 | 34.493 / 191.484 / 206.338 |
| R4_W2 | 28.027 / 78.141 / 100.147 | 27.271 / 76.409 / 99.454 |
| R4_W4 | 33.343 / 149.808 / 175.747 | 32.346 / 149.416 / 172.739 |
| R4_W8 | 27.580 / 82.863 / 91.140 | 26.709 / 81.333 / 89.552 |
| R5_W1 | 36.872 / 114.916 / 128.200 | 36.178 / 113.570 / 126.929 |
| J_COPY | 41.027 / 86.332 / 91.370 | 40.448 / 85.590 / 89.959 |
| J_SHARED | 19.517 / 70.194 / 78.547 | 19.320 / 68.981 / 78.454 |

## Twelve positions: side-by-side resource view

![Stages](stages.en.svg)

```mermaid
flowchart LR
  subgraph H["HyperRaft R5"]
    direction TB
    H1["1. Submission / admission queue<br/>5.040 / 40.603 ms<br/>Scheduling / memory"]
    H9["9. Accepted to commit dispatch<br/>23.818 / 65.372 ms<br/>Scheduling + disk + replication"]
    H12["12. Commit dispatch to business Apply<br/>7.320 / 68.985 ms<br/>Prior Apply + retrieval + scheduling"]
    H3["3. Business computation<br/>0.034 / 0.731 ms<br/>CPU"]
    H4["4. Immutable state installation<br/>0.031 / 0.717 ms<br/>CPU / allocation"]
    H5["5. Applied result to observed completion<br/>0.629 / 3.053 ms<br/>Scheduling / memory"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. Submission / admission queue<br/>0.919 / 6.961 ms<br/>Scheduling / memory"]
    J9["9. Accepted to commit dispatch<br/>8.535 / 29.264 ms<br/>Scheduling + disk + replication"]
    J12["12. Commit dispatch to business Apply<br/>9.866 / 52.758 ms<br/>Prior Apply + retrieval + scheduling"]
    J3["3. Business computation<br/>0.065 / 1.739 ms<br/>CPU"]
    J4["4. Immutable state installation<br/>0.056 / 1.579 ms<br/>CPU / allocation"]
    J5["5. Applied result to observed completion<br/>0.076 / 2.461 ms<br/>Scheduling / memory"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
```
Each node: Mean / P99. Nested positions appear in the twelve-row view above. Arrows show sequence; P99 values are not additive.

JVM pauses, GC and preemption may affect multiple intervals; resource roles are not proven exclusive costs. Stage 8 includes transport, follower persistence and ACK consumption, not pure RTT. COMMIT_DURABLE is observed after publication, not the exact volatile publication instant.

## Per-sample resources and verification

| Cell / variant / round | TPS | CPU ms/success | Java allocation KiB/success | GC ms | lifecycle RSS KiB |
|---|---:|---:|---:|---:|---:|
| fixed-default/R0_COPY/1 | 1470.5 | 1.277 | 669.880 | 43 | 970324.0 |
| fixed-default/R1_COPY/1 | 1999.9 | 0.938 | 633.125 | 40 | 964556.0 |
| fixed-default/R2_SHARED/1 | 3844.6 | 0.449 | 17.183 | 27 | 399048.0 |
| fixed-default/R3_SHARED/1 | 3224.4 | 0.503 | 17.161 | 32 | 386884.0 |
| fixed-default/R4_W1/1 | 3999.1 | 0.439 | 17.276 | 31 | 387740.0 |
| fixed-default/R4_W2/1 | 4872.4 | 0.371 | 17.048 | 28 | 389796.0 |
| fixed-default/R4_W4/1 | 4092.8 | 0.415 | 16.898 | 34 | 387528.0 |
| fixed-default/R4_W8/1 | 4861.4 | 0.356 | 16.941 | 28 | 390292.0 |
| fixed-default/R5_W1/1 | 4425.4 | 0.400 | 17.520 | 29 | 390572.0 |
| fixed-default/J_COPY/1 | 2235.4 | 0.879 | 612.122 | 38 | 944004.0 |
| fixed-default/J_SHARED/1 | 7651.4 | 0.256 | 15.980 | 17 | 355296.0 |
| fixed-default/J_SHARED/2 | 8541.5 | 0.227 | 15.708 | 19 | 346504.0 |
| fixed-default/J_COPY/2 | 2137.7 | 0.916 | 638.857 | 49 | 950940.0 |
| fixed-default/R5_W1/2 | 3968.2 | 0.447 | 17.497 | 34 | 397800.0 |
| fixed-default/R4_W8/2 | 4212.2 | 0.447 | 16.990 | 31 | 392500.0 |
| fixed-default/R4_W4/2 | 4741.1 | 0.388 | 16.839 | 26 | 388520.0 |
| fixed-default/R4_W2/2 | 4564.5 | 0.388 | 16.840 | 32 | 384600.0 |
| fixed-default/R4_W1/2 | 4105.9 | 0.413 | 17.401 | 32 | 387204.0 |
| fixed-default/R3_SHARED/2 | 3626.7 | 0.466 | 17.376 | 30 | 386116.0 |
| fixed-default/R2_SHARED/2 | 3932.1 | 0.437 | 16.899 | 26 | 390472.0 |
| fixed-default/R1_COPY/2 | 1756.5 | 1.082 | 608.379 | 46 | 968360.0 |
| fixed-default/R0_COPY/2 | 1735.8 | 1.025 | 695.503 | 44 | 957744.0 |
| fixed-default/R4_W2/3 | 3582.9 | 0.442 | 17.156 | 35 | 392276.0 |
| fixed-default/R4_W4/3 | 5432.9 | 0.330 | 17.160 | 26 | 386828.0 |
| fixed-default/R4_W8/3 | 5652.8 | 0.317 | 16.966 | 25 | 387408.0 |
| fixed-default/R5_W1/3 | 3840.8 | 0.461 | 17.162 | 29 | 390624.0 |
| fixed-default/J_COPY/3 | 1859.5 | 1.052 | 697.926 | 34 | 941032.0 |
| fixed-default/J_SHARED/3 | 8816.6 | 0.220 | 15.817 | 14 | 344168.0 |
| fixed-default/R0_COPY/3 | 1680.1 | 1.086 | 696.781 | 40 | 966308.0 |
| fixed-default/R1_COPY/3 | 1653.3 | 1.133 | 698.036 | 40 | 966420.0 |
| fixed-default/R2_SHARED/3 | 3686.9 | 0.449 | 17.252 | 29 | 391896.0 |
| fixed-default/R3_SHARED/3 | 3454.8 | 0.479 | 17.133 | 28 | 393852.0 |
| fixed-default/R4_W1/3 | 3759.9 | 0.457 | 17.042 | 35 | 389744.0 |
| fixed-history/R0_COPY/1 | 1048.4 | 1.755 | 2058.530 | 57 | 974392.0 |
| fixed-history/R1_COPY/1 | 1098.1 | 1.753 | 1934.415 | 66 | 977836.0 |
| fixed-history/R2_SHARED/1 | 4696.4 | 0.352 | 16.372 | 4 | 405692.0 |
| fixed-history/R3_SHARED/1 | 4893.7 | 0.332 | 16.177 | 6 | 403248.0 |
| fixed-history/R4_W1/1 | 4481.4 | 0.383 | 17.014 | 11 | 393624.0 |
| fixed-history/R4_W2/1 | 7108.6 | 0.242 | 16.552 | 5 | 399116.0 |
| fixed-history/R4_W4/1 | 6597.9 | 0.254 | 16.811 | 4 | 397320.0 |
| fixed-history/R4_W8/1 | 3981.7 | 0.408 | 16.427 | 5 | 399808.0 |
| fixed-history/R5_W1/1 | 3978.3 | 0.415 | 16.219 | 13 | 406080.0 |
| fixed-history/J_COPY/1 | 1146.0 | 1.699 | 2024.776 | 104 | 958324.0 |
| fixed-history/J_SHARED/1 | 11767.2 | 0.166 | 15.952 | 5 | 355628.0 |
| fixed-history/J_SHARED/2 | 14887.8 | 0.132 | 15.780 | 7 | 350856.0 |
| fixed-history/J_COPY/2 | 1173.6 | 1.663 | 2036.523 | 110 | 964844.0 |
| fixed-history/R5_W1/2 | 5889.1 | 0.283 | 16.216 | 7 | 399248.0 |
| fixed-history/R4_W8/2 | 4982.8 | 0.356 | 16.415 | 9 | 397932.0 |
| fixed-history/R4_W4/2 | 6323.0 | 0.266 | 16.339 | 9 | 396608.0 |
| fixed-history/R4_W2/2 | 5266.2 | 0.325 | 16.026 | 6 | 405604.0 |
| fixed-history/R4_W1/2 | 4930.0 | 0.354 | 16.966 | 5 | 400016.0 |
| fixed-history/R3_SHARED/2 | 5976.9 | 0.283 | 16.937 | 6 | 397824.0 |
| fixed-history/R2_SHARED/2 | 5275.5 | 0.315 | 16.999 | 4 | 402952.0 |
| fixed-history/R1_COPY/2 | 1203.5 | 1.584 | 1844.578 | 59 | 975792.0 |
| fixed-history/R0_COPY/2 | 1136.9 | 1.572 | 2063.509 | 58 | 973400.0 |
| fixed-history/R4_W2/3 | 6577.3 | 0.251 | 16.383 | 6 | 396096.0 |
| fixed-history/R4_W4/3 | 6302.0 | 0.271 | 16.603 | 5 | 397032.0 |
| fixed-history/R4_W8/3 | 6769.8 | 0.251 | 16.767 | 9 | 395280.0 |
| fixed-history/R5_W1/3 | 5826.4 | 0.293 | 16.853 | 5 | 405824.0 |
| fixed-history/J_COPY/3 | 1154.8 | 1.692 | 2027.122 | 94 | 957668.0 |
| fixed-history/J_SHARED/3 | 16282.3 | 0.120 | 15.638 | 7 | 352076.0 |
| fixed-history/R0_COPY/3 | 1063.3 | 1.687 | 2058.700 | 57 | 976668.0 |
| fixed-history/R1_COPY/3 | 1067.5 | 1.711 | 2067.026 | 65 | 976288.0 |
| fixed-history/R2_SHARED/3 | 5092.2 | 0.327 | 16.237 | 4 | 402056.0 |
| fixed-history/R3_SHARED/3 | 5005.7 | 0.344 | 16.865 | 16 | 400876.0 |
| fixed-history/R4_W1/3 | 6101.9 | 0.273 | 16.359 | 5 | 404004.0 |

## Stage evidence for each isolated change

These are separate diagnostic samples. Each cell is Mean / P99 (ms); do not subtract these values from probe-free latency.

| Phase | Before → after | Position | Before ms | After ms |
|---|---|---|---:|---:|
| 1 | R0_COPY → R1_COPY | 1. Submission / admission queue | 3.676 / 34.031 | 4.840 / 39.501 |
| 1 | R0_COPY → R1_COPY | 8. First send to first successful ACK | 12.645 / 44.637 | 14.538 / 47.328 |
| 1 | R0_COPY → R1_COPY | 9. Accepted to commit dispatch | 37.838 / 93.776 | 24.782 / 73.517 |
| 1 | R0_COPY → R1_COPY | 12. Commit dispatch to business Apply | 22.121 / 71.958 | 39.383 / 110.207 |
| 2 | R1_COPY → R2_SHARED | 3. Business computation | 0.042 / 0.750 | 0.029 / 0.685 |
| 2 | R1_COPY → R2_SHARED | 4. Immutable state installation | 0.738 / 3.274 | 0.023 / 0.603 |
| 2 | R1_COPY → R2_SHARED | 12. Commit dispatch to business Apply | 39.383 / 110.207 | 6.333 / 51.247 |
| 3 | R2_SHARED → R3_SHARED | 8. First send to first successful ACK | 11.471 / 44.970 | 9.848 / 26.260 |
| 3 | R2_SHARED → R3_SHARED | 9. Accepted to commit dispatch | 21.915 / 75.491 | 22.510 / 64.022 |
| 3 | R2_SHARED → R3_SHARED | 12. Commit dispatch to business Apply | 6.333 / 51.247 | 6.157 / 45.314 |
| 4 default | R3_SHARED → R4_W1 | 8. First send to first successful ACK | 9.848 / 26.260 | 9.776 / 31.336 |
| 4 default | R3_SHARED → R4_W1 | 9. Accepted to commit dispatch | 22.510 / 64.022 | 24.179 / 79.810 |
| 4 default | R3_SHARED → R4_W1 | 12. Commit dispatch to business Apply | 6.157 / 45.314 | 5.949 / 46.237 |
| 4 window 2 | R4_W1 → R4_W2 | 8. First send to first successful ACK | 9.776 / 31.336 | 10.412 / 29.858 |
| 4 window 2 | R4_W1 → R4_W2 | 9. Accepted to commit dispatch | 24.179 / 79.810 | 16.597 / 58.173 |
| 4 window 2 | R4_W1 → R4_W2 | 12. Commit dispatch to business Apply | 5.949 / 46.237 | 6.489 / 35.344 |
| 4 window 4 | R4_W1 → R4_W4 | 8. First send to first successful ACK | 9.776 / 31.336 | 13.077 / 53.871 |
| 4 window 4 | R4_W1 → R4_W4 | 9. Accepted to commit dispatch | 24.179 / 79.810 | 16.306 / 75.017 |
| 4 window 4 | R4_W1 → R4_W4 | 12. Commit dispatch to business Apply | 5.949 / 46.237 | 8.914 / 43.180 |
| 4 window 8 | R4_W1 → R4_W8 | 8. First send to first successful ACK | 9.776 / 31.336 | 11.629 / 26.645 |
| 4 window 8 | R4_W1 → R4_W8 | 9. Accepted to commit dispatch | 24.179 / 79.810 | 14.457 / 40.460 |
| 4 window 8 | R4_W1 → R4_W8 | 12. Commit dispatch to business Apply | 5.949 / 46.237 | 6.987 / 45.291 |
| 5 | R4_W1 → R5_W1 | 1. Submission / admission queue | 4.365 / 25.417 | 5.040 / 40.603 |
| 5 | R4_W1 → R5_W1 | 9. Accepted to commit dispatch | 24.179 / 79.810 | 23.818 / 65.372 |
| 5 | R4_W1 → R5_W1 | 12. Commit dispatch to business Apply | 5.949 / 46.237 | 7.320 / 68.985 |
| J business | J_COPY → J_SHARED | 3. Business computation | 0.061 / 1.804 | 0.065 / 1.739 |
| J business | J_COPY → J_SHARED | 4. Immutable state installation | 0.445 / 5.148 | 0.056 / 1.579 |
| J business | J_COPY → J_SHARED | 12. Commit dispatch to business Apply | 33.351 / 77.408 | 9.866 / 52.758 |

## Replication progress: pre-send wait and windows

Slot intersections include queueing, execution and owner collection, not pure disk time. Occupancy means at least one data flight is pending, not the fraction of window capacity filled. Window bytes count payload and fixed entry overhead, not JVM heap occupancy.

| Variant / round | Pre-send Mean ms | APPEND / COMMIT / READ overlap ms | Peer occupancy range | Peak flights / bytes | Memory HIT / calls | Deferred ACK | Retry / tracked |
|---|---:|---:|---:|---:|---:|---:|---:|
| R0_COPY/1 | 23.488 | 16.109 / 2.207 / 1.310 | 46.6–48.8% | 1 / 1600 | 0 / 0 | 0 | 0.0000 |
| R1_COPY/1 | 11.594 | 6.403 / 3.546 / 0.000 | 76.9–80.8% | 1 / 1600 | 194 / 200 | 0 | 0.0000 |
| R2_SHARED/1 | 9.691 | 5.032 / 2.839 / 0.000 | 77.7–78.7% | 1 / 1600 | 134 / 136 | 0 | 0.0000 |
| R3_SHARED/1 | 10.656 | 6.940 / 1.831 / 0.000 | 90.2–90.9% | 1 / 1600 | 171 / 182 | 0 | 0.0000 |
| R4_W1/1 | 10.576 | 6.178 / 1.891 / 0.000 | 86.2–88.7% | 1 / 1600 | 179 / 185 | 0 | 0.0000 |
| R4_W2/1 | 5.001 | 2.439 / 1.293 / 0.000 | 88.7–94.2% | 2 / 3200 | 179 / 277 | 0 | 0.0000 |
| R4_W4/1 | 0.781 | 0.384 / 0.000 / 0.000 | 92.6–94.1% | 3 / 3700 | 0 / 942 | 4 | 0.0000 |
| R4_W8/1 | 0.938 | 0.326 / 0.000 / 0.000 | 93.8–94.1% | 4 / 3300 | 0 / 1172 | 3 | 0.0000 |
| R5_W1/1 | 11.293 | 6.868 / 2.264 / 0.000 | 87.6–89.0% | 1 / 1600 | 181 / 212 | 0 | 0.0000 |
| R5_W1/2 | 12.686 | 7.073 / 2.802 / 0.000 | 81.9–89.2% | 1 / 1600 | 166 / 174 | 0 | 0.0000 |
| R4_W8/2 | 0.743 | 0.304 / 0.000 / 0.000 | 93.2–94.8% | 4 / 3200 | 0 / 1360 | 0 | 0.0000 |
| R4_W4/2 | 0.760 | 0.330 / 0.000 / 0.000 | 94.2–95.5% | 4 / 3200 | 0 / 2313 | 1 | 0.0000 |
| R4_W2/2 | 4.863 | 3.007 / 1.109 / 0.000 | 94.4–97.1% | 2 / 3200 | 189 / 272 | 2 | 0.0000 |
| R4_W1/2 | 12.149 | 7.608 / 2.405 / 0.000 | 87.2–88.9% | 1 / 1600 | 179 / 192 | 0 | 0.0000 |
| R3_SHARED/2 | 11.206 | 6.409 / 2.631 / 0.000 | 85.0–91.6% | 1 / 1600 | 178 / 185 | 0 | 0.0000 |
| R2_SHARED/2 | 10.082 | 5.813 / 2.688 / 0.000 | 79.8–80.2% | 1 / 1600 | 145 / 148 | 0 | 0.0000 |
| R1_COPY/2 | 9.639 | 5.766 / 2.706 / 0.000 | 79.9–80.1% | 1 / 1600 | 269 / 272 | 0 | 0.0000 |
| R0_COPY/2 | 24.813 | 16.407 / 2.163 / 1.450 | 45.9–47.7% | 1 / 1600 | 0 / 0 | 0 | 0.0000 |
| R4_W2/3 | 3.093 | 1.839 / 0.449 / 0.000 | 90.2–90.5% | 2 / 3200 | 61 / 336 | 1 | 0.0000 |
| R4_W4/3 | 1.465 | 0.542 / 0.000 / 0.000 | 88.0–88.1% | 3 / 4800 | 0 / 1842 | 2 | 0.0000 |
| R4_W8/3 | 0.964 | 0.339 / 0.000 / 0.000 | 95.0–95.2% | 4 / 3950 | 0 / 1319 | 1 | 0.0000 |
| R5_W1/3 | 11.395 | 6.638 / 2.254 / 0.000 | 82.8–85.1% | 1 / 1600 | 192 / 203 | 0 | 0.0000 |
| R0_COPY/3 | 27.108 | 17.714 / 2.249 / 1.012 | 36.5–38.7% | 1 / 1600 | 0 / 0 | 0 | 0.0000 |
| R1_COPY/3 | 9.301 | 5.519 / 2.590 / 0.000 | 81.2–81.6% | 1 / 1600 | 320 / 327 | 0 | 0.0000 |
| R2_SHARED/3 | 11.363 | 5.586 / 3.281 / 0.000 | 71.0–81.0% | 1 / 1600 | 130 / 133 | 0 | 0.0000 |
| R3_SHARED/3 | 10.841 | 6.469 / 2.079 / 0.000 | 89.0–89.7% | 1 / 1600 | 185 / 195 | 0 | 0.0000 |
| R4_W1/3 | 12.511 | 7.984 / 2.108 / 0.000 | 89.4–90.1% | 1 / 1600 | 181 / 185 | 0 | 0.0000 |

## Per-position assessment and next verification

| Position | Observed R5 vs JRaft SHARED | Improvement candidate and falsification |
|---|---|---|
| 1. Submission / admission queue | Mean difference +4.121 ms; P99 difference +33.642 ms. Negative is better; positive is worse. | Check admission after bounded owner continuation; measure monitor wait and runnable delay separately at matched inflight and cross-group load. |
| 2. Accepted to business Apply | Mean difference +12.737 ms; P99 difference +30.752 ms. Negative is better; positive is worse. | This is 9+12. Verify same-request sums and decide using E2E and tails; do not count gains twice. |
| 3. Business computation | Mean difference -0.031 ms; P99 difference -1.009 ms. Negative is better; positive is worse. | Preserve account and validation semantics. Change computation only after CPU profiling, then compare identical outcomes and snapshots. |
| 4. Immutable state installation | Mean difference -0.025 ms; P99 difference -0.862 ms. Negative is better; positive is worse. | Use paired COPY/SHARED and history buckets to validate sharing; check Java allocation, immutable old roots and complete receipts/outbox. |
| 5. Applied result to observed completion | Mean difference +0.553 ms; P99 difference +0.592 ms. Negative is better; positive is worse. | Separate future completion from driver observation; inspect callback ownership and polling cost before assigning it to protocol work. |
| 6. Storage setup / queue | Mean difference +0.166 ms; P99 difference +2.482 ms. Negative is better; positive is worse. | Inspect shared I/O queuing and owner completion collection separately from physical I/O; verify queue bounds under load. |
| 7. Leader synchronous log persistence | Mean difference +2.915 ms; P99 difference +9.924 ms. Negative is better; positive is worse. | Preserve synchronous durability. Compare force counts, batch bytes and physical metrics; recheck on dedicated storage. |
| 8. First send to first successful ACK | Mean difference +2.387 ms; P99 difference +16.099 ms. Negative is better; positive is worse. | This span includes transport, follower persistence and ACK handling. Observe each boundary and validate with isolated-network experiments. |
| 9. Accepted to commit dispatch | Mean difference +15.283 ms; P99 difference +36.108 ms. Negative is better; positive is worse. | Compare memory hits, pre-send wait, occupancy and early ACKs; retain commit eligibility and select windows using E2E outcomes. |
| 10. Commit storage queue | No comparable separate boundary; no ranking. | JRaft exposes no equivalent standalone marker; do not fill zero. Separate HyperRaft queue wait from preceding storage work. |
| 11. Commit metadata persistence | No comparable separate boundary; no ranking. | No equivalent JRaft boundary supports a direct ranking. Record metadata/directory force; any coalescing must preserve durability and recovery. |
| 12. Commit dispatch to business Apply | Mean difference -2.546 ms; P99 difference +16.227 ms. Negative is better; positive is worse. | Separate prior-business, retrieval and scheduling intersections. Exact durable publication is still needed for tD/tP/tA; earlier commit dispatch can lengthen this span. |

## Matched request-history buckets

Diagnostic samples are bucketed by accepted request number and pooled over three rounds. Wall time is not CPU/GC attribution. Allocation has whole-interval counters only; per-bucket allocation was not measured.

| Variant | Request bucket | Install Mean / P99 ms | Stage 12 Mean / P99 ms |
|---|---|---:|---:|
| R1_COPY | 1–512 | 0.443 / 2.473 | 32.146 / 83.035 |
| R1_COPY | 513–1024 | 0.531 / 2.786 | 21.806 / 68.340 |
| R1_COPY | 1025–1536 | 1.023 / 3.575 | 52.759 / 108.413 |
| R1_COPY | 1537–2048 | 0.955 / 3.604 | 50.820 / 118.354 |
| R2_SHARED | 1–512 | 0.072 / 1.301 | 15.943 / 60.979 |
| R2_SHARED | 513–1024 | 0.012 / 0.114 | 4.205 / 23.094 |
| R2_SHARED | 1025–1536 | 0.006 / 0.083 | 2.751 / 6.295 |
| R2_SHARED | 1537–2048 | 0.003 / 0.023 | 2.432 / 4.515 |
| R5_W1 | 1–512 | 0.086 / 1.401 | 16.595 / 103.628 |
| R5_W1 | 513–1024 | 0.020 / 0.417 | 5.412 / 16.999 |
| R5_W1 | 1025–1536 | 0.006 / 0.049 | 3.920 / 73.443 |
| R5_W1 | 1537–2048 | 0.014 / 0.058 | 3.355 / 16.647 |
| J_COPY | 1–512 | 0.465 / 5.818 | 46.052 / 80.643 |
| J_COPY | 513–1024 | 0.468 / 5.228 | 34.304 / 63.440 |
| J_COPY | 1025–1536 | 0.419 / 4.653 | 25.769 / 56.010 |
| J_COPY | 1537–2048 | 0.427 / 5.650 | 27.278 / 42.658 |
| J_SHARED | 1–512 | 0.132 / 3.573 | 26.009 / 61.172 |
| J_SHARED | 513–1024 | 0.050 / 1.193 | 7.456 / 21.774 |
| J_SHARED | 1025–1536 | 0.020 / 0.208 | 3.669 / 14.508 |
| J_SHARED | 1537–2048 | 0.021 / 0.031 | 2.331 / 7.636 |

The Actions artifact retains raw requests, environment, source/JAR hashes, full JFR and slot/window analyses. This report is generated after full raw revalidation. Java allocation excludes some native memory; RSS covers the whole JVM lifecycle. HyperRaft physical metrics and JRaft internal metric settings remain asymmetric; native transports and storage implementations differ.

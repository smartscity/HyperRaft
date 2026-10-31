# Phase F: three same-runner repetitions

[GitHub Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462)

All times in ms; cells show Mean / P50 / P99. Pooled quantiles use complete raw requests, never averaged quantiles.

| Position | Original HyperRaft | Retained cache HyperRaft | JRaft | Candidate mean delta |
|---|---|---|---|---|
| Whole request | 140.778 / 134.794 / 250.712 | 122.676 / 116.534 / 266.221 | 80.727 / 77.997 / 160.861 | -18.102 |
| Submission / admission queue | 2.519 / 1.667 / 15.277 | 3.057 / 1.790 / 25.168 | 0.509 / 0.139 / 5.004 | +0.538 |
| Accepted to business Apply | 136.737 / 131.134 / 246.009 | 117.487 / 111.336 / 255.568 | 78.422 / 75.707 / 157.338 | -19.250 |
| Business computation | 0.033 / 0.010 / 0.599 | 0.051 / 0.010 / 0.916 | 0.033 / 0.005 / 0.656 | +0.018 |
| Immutable state installation | 0.913 / 0.524 / 4.332 | 1.431 / 1.092 / 5.531 | 1.108 / 0.448 / 5.531 | +0.518 |
| Applied result to observed completion | 0.575 / 0.257 / 3.991 | 0.650 / 0.258 / 4.628 | 0.655 / 0.245 / 4.369 | +0.075 |
| Storage setup / queue | 0.470 / 0.167 / 3.391 | 0.480 / 0.172 / 3.925 | 0.584 / 0.245 / 5.182 | +0.010 |
| Leader synchronous log persistence | 2.542 / 1.987 / 8.376 | 3.035 / 2.442 / 8.969 | 0.967 / 0.580 / 4.619 | +0.494 |
| First send to first successful ACK | 11.970 / 10.432 / 32.154 | 13.280 / 12.266 / 34.259 | 4.468 / 3.267 / 22.475 | +1.310 |
| Accepted to commit dispatch | 33.453 / 24.712 / 133.660 | 45.846 / 39.907 / 128.736 | 4.856 / 3.575 / 23.985 | +12.393 |
| Commit storage queue | 0.323 / 0.113 / 2.530 | 0.291 / 0.108 / 2.210 | N/A | -0.032 |
| Commit metadata persistence | 1.935 / 1.454 / 5.526 | 2.036 / 1.661 / 6.414 | N/A | +0.101 |
| Commit dispatch to business Apply | 103.284 / 102.441 / 220.838 | 71.641 / 60.949 / 223.447 | 73.565 / 71.300 / 150.899 | -31.643 |

Rows 1–5 partition the whole request; 2=9+12. Other intervals overlap. Fixed-inflight, growing-history hosted diagnostics do not establish fixed-arrival latency or formal capacity.

![12 stages](phase-f-stages.en.svg)

## Per-sample distributions

| Round / position | Runtime | Requests | TPS | Mean / P50 / P99 ms |
|---|---|---|---|---|
| 1 / 1 | BASELINE | 4640 | 462.433 | 137.420 / 132.641 / 221.867 |
| 1 / 2 | CANDIDATE | 5157 | 511.237 | 124.089 / 119.138 / 260.435 |
| 1 / 3 | JRAFT | 7574 | 750.947 | 84.403 / 83.202 / 164.193 |
| 1 / 4 | JRAFT | 8131 | 807.689 | 78.447 / 76.693 / 150.516 |
| 1 / 5 | CANDIDATE | 4776 | 473.524 | 133.755 / 124.131 / 446.620 |
| 1 / 6 | BASELINE | 4359 | 432.546 | 146.373 / 138.716 / 262.699 |
| 2 / 1 | BASELINE | 4232 | 420.989 | 151.103 / 144.614 / 253.432 |
| 2 / 2 | CANDIDATE | 5139 | 506.622 | 124.848 / 119.243 / 245.854 |
| 2 / 3 | JRAFT | 7953 | 788.276 | 80.324 / 76.271 / 160.275 |
| 2 / 4 | JRAFT | 7734 | 766.286 | 82.691 / 83.826 / 140.334 |
| 2 / 5 | CANDIDATE | 5691 | 564.406 | 112.352 / 108.089 / 220.397 |
| 2 / 6 | BASELINE | 4544 | 452.095 | 140.525 / 140.553 / 245.213 |
| 3 / 1 | BASELINE | 5050 | 501.938 | 126.626 / 121.578 / 252.231 |
| 3 / 2 | CANDIDATE | 5852 | 577.611 | 109.501 / 109.089 / 190.140 |
| 3 / 3 | JRAFT | 7625 | 756.700 | 83.715 / 80.340 / 182.967 |
| 3 / 4 | JRAFT | 8444 | 839.890 | 75.509 / 68.857 / 150.767 |
| 3 / 5 | CANDIDATE | 4680 | 464.509 | 136.455 / 127.574 / 334.337 |
| 3 / 6 | BASELINE | 4401 | 437.214 | 145.349 / 135.870 / 238.918 |

## Between-sample dispersion

| Runtime | Mean min–max / CV | P99 min–max / CV | TPS min–max |
|---|---|---|---|
| BASELINE | 126.626–151.103 / 6.08% | 221.867–262.699 / 5.77% | 420.989–501.938 / 6.39% |
| CANDIDATE | 109.501–136.455 / 8.84% | 190.140–446.620 / 33.09% | 464.509–577.611 / 8.96% |
| JRAFT | 75.509–84.403 / 4.24% | 140.334–182.967 / 9.32% | 750.947–839.890 / 4.36% |

## Retrieval and task evidence

| Runtime | Logical reads | Segment calls | Inferred hit rate | Read wall mean ms | Storage monitor ≥1ms total ms | Apply tasks | Mean entries/task |
|---|---|---|---|---|---|---|---|
| BASELINE | 27226 | 27226 | 0.00% | 0.969102 | 20863.991 | 456 | 59.706 |
| CANDIDATE | 31295 | 0 | 100.00% | 0.008696 | 45.071 | 610 | 51.303 |

Read wall time measures individual operations; monitor totals are thresholded. Task queue residence is not per-request stage 12. Missing JRaft retrieval probes are not zero.

## Intersections with request wait windows

| Interval | BASELINE mean ms | CANDIDATE mean ms | JRAFT mean ms |
|---|---|---|---|
| acceptedToFirstSend | 21.415261 | 32.474288 | 0.354427 |
| afterCallbackOverlap | 100.695646 | 68.956904 | N/A |
| commitCallbackOverlap | 0.330743 | 0.358320 | N/A |
| commitIoOverlap | 1.934902 | 2.035514 | N/A |
| commitQueueOverlap | 0.323006 | 0.290536 | N/A |
| dispatchToCompute | 103.284298 | 71.641274 | 73.565478 |
| durableAndAckToCommitDispatch | 0.067808 | 0.091866 | N/A |
| leaderExecuteOverlap | 47.743212 | 61.422360 | N/A |
| leaderReadOverlap | 45.579950 | 0.321539 | N/A |
| previousBusinessOverlap | 46.382025 | 59.778172 | 66.470878 |
| uncovered | 9.961137 | 9.897375 | 7.094599 |

Intersections show concurrent work, not independent causal proof. An existing Apply task can precede the owner callback; commit categories are clipped by exact interval intersection.

## Provenance

- BASELINE: `d301fd779fdf8e6f6a351de2ec889f8811866240`; tree SHA256 `1bf0458dabf3db9276cfd1504a1e3c394b2e3e3bdc1699fa0e1550a2159ae899`
- CANDIDATE: `83c9c063ddd1623db944ab7e12bbf7f3ea432173`; tree SHA256 `ce6b48df812dd048004f87e0f82d556d8f24d9fb411bb0b8851b014aefe630f7`
- Common harness: `83c9c063ddd1623db944ab7e12bbf7f3ea432173`

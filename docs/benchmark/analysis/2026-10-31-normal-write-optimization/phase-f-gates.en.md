# Phase F: gates, retrieval and replication-window evidence

Only the separate diagnostic is used here; do not subtract from the probe-free matrix. Means are request-weighted; percentiles are not averaged. Storage slot types partition each wait; peer occupancy and owner-return timing overlap and must not be added.

| Wait intersection / ms | Original | Retained cache |
|---|---:|---:|
| admissionOutsideStorageSlots | 0.340 | 0.380 |
| admissionPostIoOwnerReturnOverlap | 0.372 | 0.344 |
| admissionStorageAPPEND | 1.481 | 2.008 |
| admissionStorageCOMMIT | 0.578 | 0.563 |
| admissionStorageREAD | 0.120 | 0.105 |
| admissionStorageUNKNOWN | 0.000 | 0.000 |
| admissionTotal | 2.519 | 3.057 |
| preSendOutsideStorageSlots | 2.621 | 4.479 |
| preSendPostIoOwnerReturnOverlap | 2.366 | 3.051 |
| preSendStorageAPPEND | 16.045 | 24.484 |
| preSendStorageCOMMIT | 1.633 | 2.194 |
| preSendStorageREAD | 1.116 | 1.318 |
| preSendStorageUNKNOWN | 0.000 | 0.001 |
| preSendTotal | 21.415 | 32.474 |

## Per-sample peer windows and retransmissions

| Runtime / round / position | Configured data window | Peer occupancy min–max | Tracked data flights | Protocol retries | Empty probe retries | Left / right censored | Mean entries / flight |
|---|---:|---|---:|---:|---:|---|---:|
| BASELINE / 1 / 1 | 1 | 40.20%–44.40% | 718 | 0 | 0 | 0 / 0 | 12.925 |
| CANDIDATE / 1 / 2 | 1 | 38.54%–42.20% | 603 | 0 | 0 | 0 / 0 | 17.104 |
| CANDIDATE / 1 / 5 | 1 | 39.65%–41.71% | 580 | 0 | 0 | 0 / 0 | 16.469 |
| BASELINE / 1 / 6 | 1 | 43.97%–47.99% | 791 | 0 | 0 | 0 / 0 | 11.021 |
| BASELINE / 2 / 1 | 1 | 39.46%–46.01% | 693 | 0 | 0 | 0 / 0 | 12.214 |
| CANDIDATE / 2 / 2 | 1 | 37.07%–41.75% | 605 | 0 | 0 | 0 / 0 | 16.988 |
| CANDIDATE / 2 / 5 | 1 | 37.75%–42.54% | 620 | 0 | 0 | 0 / 0 | 18.358 |
| BASELINE / 2 / 6 | 1 | 40.01%–44.37% | 715 | 0 | 0 | 0 / 0 | 12.710 |
| BASELINE / 3 / 1 | 1 | 35.61%–40.24% | 633 | 0 | 0 | 0 / 0 | 15.956 |
| CANDIDATE / 3 / 2 | 1 | 33.18%–36.46% | 482 | 0 | 0 | 0 / 0 | 24.282 |
| CANDIDATE / 3 / 5 | 1 | 31.60%–36.48% | 495 | 0 | 0 | 0 / 0 | 18.909 |
| BASELINE / 3 / 6 | 1 | 38.20%–41.64% | 635 | 0 | 0 | 0 / 0 | 13.861 |

These are observed Raft protocol retransmissions, not driver reruns. Failed measurement samples are not automatically retried. JRaft native configuration permits pipelining (limit 256), but equivalent occupancy probes are absent; configuration is not observed concurrency.

## Retrieval and Apply queueing

| Runtime | Logical reads | Cache hits / segment calls | Read wall mean ms | Apply task queue mean ms | Entries / task | Storage monitor ≥1ms total ms | Cache monitor ≥1ms total ms | JVM GC pause total ms |
|---|---:|---|---:|---:|---:|---:|---:|---:|
| BASELINE | 27226 | 0 / 27226 | 0.969102 | 0.113893 | 59.706 | 20863.991 | 0.000 | 460.979 |
| CANDIDATE | 31295 | 31295 / 0 | 0.008696 | 0.297453 | 51.303 | 45.071 | 25.215 | 626.142 |

Apply task queueing is not request stage 12; a short queue does not exclude prior business/retrieval work. Monitor observations include only waits ≥1ms. Aggregate GC does not explain an individual request tail. Equivalent JRaft retrieval/monitor probes are N/A.

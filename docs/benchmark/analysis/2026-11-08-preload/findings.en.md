# Findings, stage changes and actual validation

**Named first-use class loading moved to startup, but default startup has not demonstrated a consistent probe-free first-write gain.** H three-trial probe-free mean is A 52.163 → S 54.626 ms (+4.72%); B is 41.579 ms (-20.29% versus A). B J is 14.730 ms: H remains 26.849 ms higher, or 2.82 times J.

These are three independent first-write observations, not statistical significance or steady-state conclusions. H default startup is slightly faster in the first two trials, but trial 3 rises from 55.917 to 68.714 ms and raises the mean. B is not faster every time either: trial 2 rises from A 45.865 to 57.925 ms. Do not select only favorable samples.

## 1. What default startup actually fixes

Previously, extracting the first request created the first Appends work object and triggered loading; first account Apply loaded AccountComputation. Runtime now initializes the former during replica assembly, and the account application initializes the latter during state-machine construction. Both account adapters use the same preparation; Runtime has no account dependency.

All S/B diagnostic samples confirm that named class loading ends before readiness by more than the observed clock-alignment uncertainty. Qualification also requires empty pre-request history and no prepare/apply; each replica ultimately executes exactly once. No hidden warmup write precedes measurement.

| Metric (three diagnostic trials) | A ms | S ms | B ms | S − A | B − A |
|---|---:|---:|---:|---:|---:|
| H 1.4 | 17.772 | 2.509 | 0.648 | -15.263 ms / -85.88% | -17.124 ms / -96.35% |
| H 3 | 31.988 | 3.378 | 2.672 | -28.610 ms / -89.44% | -29.316 ms / -91.65% |
| J 3 | 19.278 | 1.314 | 1.087 | -17.964 ms / -93.18% | -18.191 ms / -94.36% |

J has no same-boundary 1.4 measurement, so it remains N/A, not absence of indexing. S 1.4 no longer contains the previous Appends load, but its remainder is not pure CPU. Trial-1 reserve has 1.816 ms wall and 0.066 ms complete-call CPU; their difference is not automatically GC, locking or OS scheduling. B wall is 0.041 ms. This locates time inside the call without assigning the entire B/S difference to loading.

Position 3 still varies: three replicas share a JVM, and different replicas may first trigger shared helpers or lambdas. Class initialization neither executes the algorithm nor finishes JIT. S H position 3 ranges from 0.035 to 5.725 ms; its minimum is not the normal value for every cold first write.

## 2. Where observations improve or regress

The table lists non-overlapping main-path positions using three-trial diagnostic means. Negative is shorter, positive longer. These are observed changes, not proof that initialization exclusively caused each one, and cannot explain a separate probe-free request.

| Engine | Position | A ms | S ms | B ms | S − A ms | B − S ms |
|---|---:|---:|---:|---:|---:|---:|
| HYPERRAFT | 1 | 26.148 | 14.873 | 9.596 | -11.274 | -5.278 |
| HYPERRAFT | 9 | 19.867 | 20.096 | 21.113 | +0.229 | +1.017 |
| HYPERRAFT | 12 | 10.364 | 12.960 | 5.610 | +2.596 | -7.351 |
| HYPERRAFT | 3 | 31.988 | 3.378 | 2.672 | -28.610 | -0.706 |
| HYPERRAFT | 4 | 2.013 | 2.137 | 3.240 | +0.124 | +1.103 |
| HYPERRAFT | 5 | 10.388 | 11.750 | 9.768 | +1.362 | -1.982 |
| JRAFT | 1 | 7.811 | 6.744 | 4.298 | -1.066 | -2.447 |
| JRAFT | 9 | 17.763 | 15.607 | 15.448 | -2.156 | -0.159 |
| JRAFT | 12 | 3.015 | 5.381 | 2.104 | +2.366 | -3.277 |
| JRAFT | 3 | 19.278 | 1.314 | 1.087 | -17.964 | -0.227 |
| JRAFT | 4 | 2.427 | 3.883 | 2.974 | +1.456 | -0.909 |
| JRAFT | 5 | 3.324 | 3.875 | 3.127 | +0.552 | -0.749 |

H S gains concentrate in positions 1/3, while 12/5 means increase. Additional B versus S mainly shortens 12/1/5, but 9 and installation position 4 increase. Position 6 also rises by 2.759 ms; it is already inside a larger path view and must not be added again to E2E.

S position 12 in trial 1 still loads AccountCodec$Reader, overlapping 6.285 ms; decoding and field reading total 10.372 ms. This is active decoding preparation, not simply waiting for a thread. B moves Reader loading before the request but still encounters DataInputStream/lambda first-use paths; decoding is not fully warmed.

## 3. Remaining JRaft gaps and specific next steps

| B diagnostic main path (three-trial mean) | H ms | J ms | H − J ms |
|---|---:|---:|---:|
| 1 | 9.596 | 4.298 | +5.298 |
| 9 | 21.113 | 15.448 | +5.666 |
| 12 | 5.610 | 2.104 | +3.506 |
| 3 | 2.672 | 1.087 | +1.585 |
| 4 | 3.240 | 2.974 | +0.266 |
| 5 | 9.768 | 3.127 | +6.641 |

**Next isolate initialization still occurring on the first request, by component owner.** B trial-1 9.1 is 16.640 ms: submitAppend self wall is 8.518 ms, with 4.942 ms overlapping same-thread StorageWrite$Append loading. AppendReplicationPlan$Offer loading overlaps another 1.015 ms there. These types are outside this B catalog. This is task construction, not eight milliseconds already writing disk. A next experiment can prepare these Runtime-owned types during assembly; account Reader/Writer belongs to codec startup construction, not Runtime. Test each group independently without fake business warmup. **These additional candidates are NOT RUN.**

**Then address handoff and result observation.** B trial-1 1.4 is only 0.616 ms, but admission remains 9.707 ms: 1.1 is 5.607, 1.2 is 1.653 and 1.3 is 1.832 ms. Position 1.1 retains 3.303 ms uncovered, and 1.3 mixes publication/consumer handoff; these are not all waiting for Appends loading. Position 5 still differs in polling and result codecs. Add lightweight correlation at these boundaries, then independently test notification versus polling while preserving receipt, failure and leadership semantics.

**The commit file is a different dependency that preloading cannot remove.** H still passes through 10/11 before Apply; B position 11 averages 2.032 ms. J has no corresponding standalone commit-file write. Coalescing it requires a separate recovery-boundary design and crash-recovery validation, outside this initialization change.

**The precise stage behind the probe-free S regression remains UNKNOWN.** Probe-free controls have no 1–12 events; a different deeply instrumented JVM cannot supply their breakdown. Keep true probe-free controls and add independent repetitions plus low-cost timestamps for validation. Do not remove trial 3 or claim inevitable default regression from three samples.

## 4. Decisions and tested scope

| Option | Established | Unproven / decision |
|---|---|---|
| S | Named Runtime/account types load before readiness; diagnostic 1.4/3 decrease | Retain startup responsibility correction; do not claim consistent probe-free gains or J parity |
| B | Symmetric finite preload; H probe-free mean decreases 20.29% | Individual regressions and uncovered types remain; keep explicit experiment, not a blanket production Runtime catalog |
| Historical T1 / T3 / T6 | Original sustained-load reports preserved | Not rerun here; do not reject all notification, batching or lock approaches |

## 5. Actual validation and provenance

Final [Actions 42468333347](https://github.com/smartscity/HyperRaft/actions/runs/42468333347) succeeds at d81961d. The matrix takes 396.777 s: 36/36 first writes, 18/18 atomic traces, with independent remote reduction passing. The report commit adds offline documentation/evidence without changing measured production or Java implementation.

Fresh checks: 134 Python tests, six normalStageTest and seven singleWriteTest executions pass. The completed clean build / 153 gates come from e271510, run 42466112398: 791 Java executions passed, zero failures/errors, plus five conditional native placeholders skipped in standard test; explicit native tasks pass. The 198 integration tests are included. Inheritance verifies unchanged source, artifact hash, JUnit and gates; it is not represented as a second full suite at d81961d.

Three failed/incomplete runs remain: two Gradle download failures and one 20/36 matrix rejected due to a later higher-index send. The corrected matrix is rerun in full without combining samples. Only later unbound higher-index sends are separated; in-request leadership changes and target-index replays remain rejectable. Raw events are not deleted.

- [Artifact 13612971683](https://github.com/smartscity/HyperRaft/actions/runs/42468333347/artifacts/13612971683): 117760711 bytes; SHA-256 `88cbc5d9aac398bb063082e6b13dba69c87e73a3007e1dfefb912a03e711f73d`.
- [Startup load evidence](startup-evidence.json) / [Request scope evidence](request-scope-evidence.json)
- [Raw manifest](../../evidence/2026-11-08-preload/42468333347/manifest.json) / [Measurement receipt](../../evidence/2026-11-08-preload/42468333347/receipt.json)
- [Inherited gate](../../evidence/2026-11-08-preload/42468333347/inherited-gate.json) / [Full gate report](../../evidence/2026-11-08-preload/42466112398/gate-results.md)
- [Local verification](../../evidence/2026-11-08-preload/42468333347/validation.json)
- [Complete twelve-position report](README.en.md)

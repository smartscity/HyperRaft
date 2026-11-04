# Normal writes: implementation and verification of five changes

The five implementations are recorded in five separate local commits. Only executed correctness checks are claimed; new performance gains are not verified. Earlier reports are preserved.

| Phase | Commit | Change | Targeted checks |
|---|---|---|---:|
| 1 | `5d91d7f` | Durable cached replication bypasses the I/O slot | 211 |
| 2 | `452267e` | Shared immutable account histories in both engines | 15 |
| 3 | `db43e64` | Early ACK observation separated from commit eligibility | 144 |
| 4 | `3e4935c` | Count- and byte-bounded replication window experiments | 157 + 4 + 4 |
| 5 | `a337f09` | Bounded owner continuation and shorter inbox monitor | 143 |

Phase counts come from their JUnit summaries and overlap; do not sum them into a unique test total. Phase 4 also passed 77 Python checks; the final script suite has 79. Standard benchmark tests: 82, zero failures, four skipped; six explicit probe checks passed separately.

## Final gate

<!-- FINAL_GATE_BEGIN -->
FAIL — Final full build: BUILD FAILED in 21m 17s. Standard JUnit: 759 tests, 1 failures, 0 errors, 4 skipped; integration: 198 tests, one failure. The explicit probe task separately passed 6 tests. The 79 Python analysis tests and six gate-generator tests passed.

Current Gate totals: 153; PASS=152; FAIL=1; MISSING_TEST=0; MISCLASSIFIED=0.

Unresolved gate: `HR-MULTI-005`. `FaultRaftAcceptanceTest#distinctGroupLeadersAndGroupScopedFailoverStayIsolated` expected Group C leader node 2 but observed node 1. The trace does not establish whether leadership changed during setup or after Group A isolation. Cause: UNKNOWN. Assertions and production election settings were not weakened, and a rerun has not replaced the failure.

The initial clean build failed. The final corrective build was incremental and also failed. UP-TO-DATE modules reuse valid Gradle outputs; this is not a claim that every test ran again in the final invocation. Isolated phase passes do not establish a passing whole-repository gate.
<!-- FINAL_GATE_END -->

The first clean build failed one of 198 integration tests. The second build failed two of 198. These failures are retained and must not be relabeled as passes.

Follow-up diagnosis and corrections:

- A second Leader lookup could return -1. The fixture retains its successful observation and waits until every replica has the committed current-term prefix.
- Local append guarantees local durability only. An applied-index threshold did not identify the command after an election could replace an uncommitted position. Setup now uses real client completion after committed Apply, with retries disabled.
- UDP reply port 52483 collided during registration. The SBE fixture now uses the existing non-ephemeral listener reservations. Production client allocation is unchanged.
- Final snapshot data, ordering and cross-Group isolation assertions remain. Five snapshot scenarios and related SBE/snapshot checks passed with the correct completion boundary and startup barrier; the mapped gate method still executes all five scenarios.

## Flow differences (structural view, not measured timing)

```mermaid
flowchart LR
  subgraph B["Before / COPY"]
    direction TB
    B1["1 Admission waits for owner"] --> B9["9 Before commit: hot retrieval still takes I/O slot"]
    B9 --> B12["12 Before Apply: prior state installation"]
    B12 --> B4["3/4 Compute and install: copy full history"] --> B5["5 Result delivery"]
    B9 -.-> BD[("6/7/10/11 Disk and I/O queues")]
    B9 -.-> BN["8 Network + follower disk + ACK handling"]
  end
  subgraph A["Candidate / SHARED / default window 1"]
    direction TB
    A1["1 Bounded continuation; handlers outside monitor"] --> A9["9 Durable memory HIT sends directly; observe ACK before eligibility"]
    A9 --> A12["12 Prior business uses structural sharing"]
    A12 --> A4["3/4 Same semantics; incremental immutable roots"] --> A5["5 Deliver after committed Apply"]
    A9 -.-> AD[("Durability constraints retained; asynchronous cold MISS")]
    A9 -.-> AN["Network and follower persistence; windows 2/4/8 experimental"]
  end
```

All new timing: NOT_RUN / NOT_VERIFIED. Resource names identify participants, not exclusive disk/network/JVM causation. Position 2 equals same-request 9+12; stage P99s cannot be added.

## Performance acceptance and access blocker

<!-- REMOTE_BEGIN -->
TIMING_NOT_RUN / REMOTE_NOT_VERIFIED. No timing request was committed, no task changes were pushed, and no new Benchmark was started. The prepared workflow requires the full build and all 153 gate mappings before timing. The five implementations have separate local commits; subsequent fixture, harness, workflow and report changes remain uncommitted because full verification failed.
<!-- REMOTE_END -->

The GitHub connector transport failed, HTTPS credentials were unavailable, and in-app navigation failed. SSH access to the test branch works. The user chose to complete executable work and retain the blocker. An SSH push is not proof of Actions or benchmark success.

Prepared experiment: 11 variants × three rounds × three cells = 99 serial samples. Probe-free work has 4,096 requests with empty/4,096 initial history; diagnostics use 2,048 requests. Measurement budget: 4,200 seconds; child budget: 120 seconds; stop on invalidity, no automatic retry.

One final harness pairs the old runtime, phase runtimes, and JRaft COPY/SHARED. The default window remains 1. Only full raw validation enables bilingual timing, resource, history-bucket and isolated-change reports. No speedup percentage is currently established.

Limits: exact durable-publication tD/tP/tA decomposition is not implemented; allocation has interval counters, not history-bucket attribution; same-JVM hosted samples are not dedicated, multi-machine capacity or an SLA.

## Evidence and reproduction

- [Engineering ledger](../../../engineering/Normal-Write-Five-Changes-2026-10-31.md)
- [Previous preserved report](../2026-10-31-normal-write-optimization/final-report.en.md)
- [Bounded Actions workflow](../../../../.github/workflows/benchmark-write-five.yml)
- [Comparison and validation script](../../../../scripts/benchmark/normal_five_changes.py)
- [Bilingual report generator](../../../../scripts/benchmark/normal_five_report.py)

Next, capture each node role/term/leader before and after fault injection, establish the initial leader premise, and compare baseline and candidate with the same fixture. This result alone cannot identify which optimization caused the change; increasing timeouts or removing isolation assertions would not resolve it.

- [Local verification record](../../evidence/2026-10-31-five-changes/local/verification.json)
- [Final gate mapping](../../evidence/2026-10-31-five-changes/local/gate-results.md)
- [Raw verification archive](../../evidence/2026-10-31-five-changes/local/verification-evidence.tar.gz)

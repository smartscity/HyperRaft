# Benchmark platform execution evidence

Current phase 2: [independent Client + 3/5 Server JVM evidence](phase2/README.md).
The remainder of this document records **phase 1** and is not a claim that its
build/test counts were rerun during phase 2.

Verified on 2026-10-24 in the isolated `benchmark-platform` worktree, based on
`c71bf117c6673b760a6d944894bdaf5335dacb91`. Results from the concurrently modified
primary checkout are not final acceptance evidence for this change.

## Final bounded Smoke

The actual installed harness ran three Raft servers and one Client in one JVM,
using real loopback Aeron UDP, separate replica directories, current segmented
WAL durability and public Client writes. Settings: one Group, 32-byte payload,
four submitter threads, eight inflight, closed loop, 10-second warmup and
20-second measurement. All replicas passed the Counter correctness check.

| Observation | Actual value |
| --- | ---: |
| Submitted / succeeded | 168 / 168 |
| Failed / backpressured / UNKNOWN_OUTCOME | 0 / 0 / 0 |
| Schedule misses | 0 |
| Measurement plus drain | 20.605203184 seconds |
| Successful TPS | 8.153280436 |
| P99 / P99.9 | 1526.726656 / 1526.726656 ms |
| Installed artifact checksums verified | 36 |

This is **Smoke only**, on a development Intel i7-9750H Mac (12 available CPU
threads, 16 GiB RAM, APFS, Temurin 21.0.12.1+1). Client/Servers share CPU and disk.
The working tree was dirty because this implementation had not yet been
committed. Its full source fingerprint is
`838d04c6416b58023ad26a4532e55ab38bf6952f233d88a015fcbc5328f1d1ab`.
The production/build-source fingerprint verified against the installed package is
`1c14a0416f533f93ee01cc46f463092ef22831f77a8c92915c2ceb198217c241`.
Subsequent changes only add evidence/documentation; the code fingerprint is
checked again before committing. P99.9 has only 168 samples; neither tail
percentile supports a formal performance or regression conclusion.

- [Final Markdown report](2026-10-24/final/report/report.md)
- [Final HTML report](2026-10-24/final/report/report.html)
- [Full result and provenance](2026-10-24/final/report/summary.json)
- [Installed JAR/script manifest](2026-10-24/final/benchmark-build.json)
- [Raw run, logs and histogram](2026-10-24/final/raw-run/)

The identical final source/environment resumed `quick-r1` without new workload.
Merging original and resumed copies counted it once. The raw run was archived
immutably and its history index generated. An attempted formal comparison of
this local dirty-source result returned `NOT_COMPARABLE` for the expected
reasons; no baseline was promoted. The process completed and its unique data
root was removed, leaving only the data-root admission lock file.

An earlier Smoke in `2026-10-24/raw-run/` recorded 106 successes and no failed,
backpressured or unknown outcomes. It predates binary-provenance enforcement
and final report refinements. Its original outputs are retained for traceability,
not used as a baseline or as evidence that TPS improved between the two runs.

## Build and correctness validation

| Check actually executed | Result |
| --- | --- |
| Java 21 `./gradlew clean build --offline --no-daemon --console=plain` | PASS, 18m 8s |
| Normal Java tests | 551; 0 failures/errors/skips |
| Included integration tests | 178; 0 failures/errors/skips |
| Opt-in Benchmark framework tests | 20; 0 failures/errors/skips |
| Python platform policy tests | 22 PASS |
| Existing gate-generator tests | 5 PASS |
| actionlint 1.7.12, checksum-verified official binary | Three workflows PASS; optional shellcheck/pyflakes not installed |
| Final `:hyperraft-benchmark:installDist` | PASS, 16s |
| ACTIVE_GATE / ARCHITECTURE_GATE | 131/131 and 22/22 PASS |
| MISSING_TEST | 0 |

The opt-in framework suite was run separately before the normal build. Normal
`clean build` excludes that module and does not execute a timed Benchmark.
[Validation JSON](2026-10-24/validation.json), [build log](2026-10-24/clean-build.log),
[framework JUnit XML](2026-10-24/benchmark-tests/) and [current gate evidence](2026-10-24/gate-results.md)
retain the actual counts and commands. Final Java runtime sources were unchanged
between the framework tests and final Smoke. Synthetic Python policy fixtures
are correctness tests, never benchmark measurements.

## Limits

GitHub-hosted/self-hosted workflow execution, nightly/release matrices,
30-minute soak, independent Server/Client JVMs, multiple machines, dedicated
Client CPUs/devices, 1000 Groups and JRaft: **NOT_RUN / not delivered in phase 1
where indicated in the runbook**. Storage force and queue-wait timing stay
UNKNOWN in these results. Passing gates and Smoke do not prove all Raft failure
combinations, sustained capacity or a performance SLA. No push, tag, release,
remote deployment or baseline publication was performed.

The main checkout acquired concurrent production changes during the task.
Automatic approval review rejected restoring/removing this task's initial
files there because it could overwrite concurrent work. Those early drafts
were left in place; the final, verified implementation is on the isolated
`codex/benchmark-platform` branch/worktree.

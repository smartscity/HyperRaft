# Continuous Benchmark platform completion review

Status: **IMPLEMENTATION AND LOCAL CORRECTNESS VERIFIED**. Timed measurement
acceptance is **NOT RUN**. Remote CI is delivered through the test branch PR checks.
Scope: the Phase 1 platform in
[the owning design](Benchmark-Platform.md), based on local `3e4905f`.
The user authorized completion, commit and GitHub Actions correctness testing.
The existing no-Benchmark instruction remains effective; timed Smoke and full formal
baseline, remote multi-machine measurements, JRaft comparison, merge and release
remain outside this delivery.

## Findings addressed

| ID | Finding | Resolution / verification |
|---|---|---|
| B-01 | Mixed-environment samples could produce VALID medians | Reporting policy rejects aggregation; synthetic regression covers the boundary |
| B-02 | Quick CI built the runner without Java or normal integration gates | Separate verify job runs the complete opt-in clean build and requires all current gates to pass |
| B-03 | Persisted case, raw histogram and managed executor behavior lacked direct tests | Six Java platform tests cover strict fields, repetition identity, schedule arithmetic, raw bins, shutdown and measured data provenance |
| B-04 | README/package-map still described paused work and obsolete storage format | Current scope, Tools dependency, segmented WAL contract and historical evidence are synchronized |
| B-05 | Gate reporter always printed Benchmark NOT RUN and could exit successfully with missing gates | Explicit execution-scope option and checked CI exit; existing default is preserved |
| B-06 | Direct Java case invocation bypassed Python Phase 1 resource caps | BenchmarkCase enforces the same bounds before creating servers; invalid-file regression includes 1000 Groups and excessive request budgets |
| B-07 | Budget exhaustion marked previously completed cases as failed | Only remaining cases are marked; a synthetic child-process regression verifies the successful receipt and directory cleanup |
| B-08 | Automatic PR measurement conflicted with the existing no-Benchmark constraint | PR runs correctness verification only; timed measurement requires explicit manual opt-in |
| B-09 | A failed CI build could upload a previously checked-in PASS gate report | Upload only the run-specific copy created after this run's build, gates and document checks succeed |
| B-10 | Remote main added Maven/Gradle parity checks while this PR was running; its older POMs missed two current dependency edges | Integrate main `e450c4a` into the test branch, retain Transport Jackson compile scope and Integration Test Control App test scope; rerun publication-policy/parity checks and final CI |
| B-11 | Healthy transfer test waited for the live Leader but raced the separately published Admin sample | Wait for the same-term Admin Leader sample before the sole Prepare; retain all real quorum, lost-reply, single-Start and outcome assertions without changing production behavior or timeouts |

## Ownership and architecture review

BenchmarkRunner remains the sole workload engine and uses public Client calls.
BenchmarkCase owns immutable input validation; BenchmarkExecution owns one
cluster/data lifecycle; BenchmarkEnvironment captures actual provenance;
BenchmarkExecutors reuses the Tools factory and managed handles. Python planning,
execution and evidence policy remain separate. No production Raft state, API,
wire or persistence format changes are introduced. Registry's unrelated
method-reference change is excluded.

Adapter/Value Object, Factory/Template Method, Pipeline and Policy are reused.
No new protocol state or variation requires State, Strategy subclasses, Builder,
Abstract Factory or a generic event/observer framework. No extra core mutable
fields, unbounded queues or per-Group worker pools are added.

## Validation scope and evidence boundaries

- Python policy tests and gate-parser tests: synthetic data, not measurements.
- Benchmark Java framework tests include real same-JVM Aeron server instances;
  deterministic platform tests separately verify input/evidence/resource contracts.
- Final build uses an isolated copy of the baseline plus task files, preserving
  unrelated worktree edits. Source fingerprints bind that copy to the commit.
- Timed quick Smoke and formal Benchmark: NOT RUN, preserving the earlier user
  constraint. Quick measurement jobs require explicit manual opt-in and are
  skipped on this pull request. End-to-end measurement acceptance remains pending.
- Quick Actions uses hosted Ubuntu and Java 21; a draft PR tests the current local
  baseline plus this change without merging remote main. Remote main was
  `614df49` when inspected; preceding local commits are inherited prerequisites.
- Nightly/release lab profiles are implemented configuration, not executed lab
  acceptance. No sustainable TPS, SLA, formal baseline or multi-machine result is claimed.

## Executed verification

All commands used Java 21 (Temurin 21.0.12.1+1) and the isolated source copy.
The full clean build passed in 21m 46s: **628 tests, including 185 integration
and 22 Benchmark framework tests; 0 failures, errors or skips**.

```bash
./gradlew -PincludeBenchmark=true clean build :hyperraft-benchmark:installDist --offline --no-daemon --console=plain
```

The final case-resource checks, scheduler budget fix, PR measurement guard and
package-map authorization wording were finalized after that build started.
[The input delta](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/follow-up-input-changes.json)
identifies those six files. The final Java adapter/tests passed six additional
platform tests; the package-map change passed its one architecture test. The
Python scheduler/policy suite passed **19/19**, and gate parser tests passed
**6/6**. The last workflow revision passed YAML parsing and PR guard inspection.

```bash
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:test --tests '*BenchmarkPlatformTest' :hyperraft-benchmark:installDist --offline --no-daemon --console=plain
./gradlew :hyperraft-runtime:test --tests '*ModuleGraphArchitectureTest' --offline --no-daemon --console=plain
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py' -v
python3 scripts/test_generate_gate_results.py
```

The final installDist executable's `environment` command successfully captured
actual Java/storage/source metadata without starting a workload. Suite planning
passed: quick 1 iteration, nightly 18, release 94; the largest release shard's
worst-case serial budget is 14,220 seconds, below the 19,800-second scheduler limit.
These are validated plans, not measured runs.

Current gates: **ACTIVE_GATE 131/131 PASS; ARCHITECTURE_GATE 22/22 PASS;
MISSING_TEST 0**. Gate generation uses the full clean-build XML overlaid with the
final seven targeted test results, retaining unchanged test evidence. Both full
and final input fingerprints cover 864 build/verification inputs; the unrelated
Registry edit is excluded and preserved. See [current gate results](../testing/gate-results.md).

Document checks cover every repository Markdown file and local link; see
[the link scan](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/docs-links.json).
All **45 Mermaid diagrams rendered successfully** with Mermaid 11.12.0 and real
Chromium. The updated ownership UML and CI flow were visually inspected. Diagram
source hashes bind render results to the final design text. Architecture and
Design Pattern reviews passed: no production ownership, public contract,
persistence or wire changes, no additional core state or per-Group pools.

## Remote validation and completion boundary

The separate `codex/benchmark-platform-validation` branch is submitted as a draft
PR for GitHub Actions verification. Its base includes 20 existing local commits
beyond the inspected remote main; this task does not merge those commits into
main. The PR checks and final delivery message carry actual remote run results;
this local report does not claim CI passed before it ran.

Quick's `verify` job executes the full final source tree, Python tests, required
gates and document links. `measure` and `report` are skipped for pull requests.
The gate artifact is copied into ignored run output only after verification;
an early failure cannot publish the previous checked-in PASS report as new evidence.
This CI-only follow-up to `aa42b7f` changes the workflow and this report; the retained
864 input fingerprints describe the verified implementation commit. The follow-up
passed YAML/ordering/artifact-path checks and is validated by the final PR run.
Nightly/release lab execution, timed quick Smoke, formal baseline, multi-machine
isolation, JRaft comparison, release and deployment remain **NOT RUN** or outside
Phase 1. The delivered code and correctness evidence do not claim full platform
measurement acceptance or prove protocol correctness.

During remote validation, main advanced to `e450c4a` with Maven publication build
support. The PR merge build exposed two POM/Gradle mismatches. The test branch
integrates that upstream history and corrects only those dependency declarations;
it does not merge the PR into main or authorize publication. The retained local
628-test proof predates this build-system integration. Final merged-tree proof is
provided by the PR's Gradle, Maven, offline signed-rehearsal and quick verification
jobs, with their actual results linked in the delivery message and PR description.

## Per-file code and design consistency review


| File | Change / validation |
|---|---|
| [`.github/workflows/benchmark-nightly.yml`](../../.github/workflows/benchmark-nightly.yml) | PR measurement guard and Java 21 jobs; YAML parse PASS; remote execution recorded in PR checks |
| [`.github/workflows/benchmark-quick.yml`](../../.github/workflows/benchmark-quick.yml) | PR measurement guard and Java 21 jobs; YAML parse PASS; remote execution recorded in PR checks |
| [`.github/workflows/benchmark-release.yml`](../../.github/workflows/benchmark-release.yml) | PR measurement guard and Java 21 jobs; YAML parse PASS; remote execution recorded in PR checks |
| [`.gitignore`](../../.gitignore) | Ignore generated Python cache files; diff review |
| [`AGENTS.md`](../../AGENTS.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`README.md`](../../README.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`docs/04-Module-Architecture/13-Package-Map.md`](../../docs/04-Module-Architecture/13-Package-Map.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`docs/engineering/Benchmark-Platform-Acceptance-2026-10-24.md`](../../docs/engineering/Benchmark-Platform-Acceptance-2026-10-24.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`docs/engineering/Benchmark-Platform.md`](../../docs/engineering/Benchmark-Platform.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`hyperraft-benchmark/README.md`](../../hyperraft-benchmark/README.md) | Scope, ownership, API/data provenance and historical status synchronized; link/UML validation PASS |
| [`hyperraft-benchmark/build.gradle.kts`](../../hyperraft-benchmark/build.gradle.kts) | Tools dependency and installable CLI; clean build and installDist verification |
| [`hyperraft-benchmark/config/nightly.json`](../../hyperraft-benchmark/config/nightly.json) | Bounded suite definition; plan/schema/partition validation PASS; timed execution NOT RUN |
| [`hyperraft-benchmark/config/quick.json`](../../hyperraft-benchmark/config/quick.json) | Bounded suite definition; plan/schema/partition validation PASS; timed execution NOT RUN |
| [`hyperraft-benchmark/config/release.json`](../../hyperraft-benchmark/config/release.json) | Bounded suite definition; plan/schema/partition validation PASS; timed execution NOT RUN |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkCase.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkCase.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkEnvironment.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkEnvironment.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkExecution.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkExecution.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkExecutors.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkExecutors.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkMain.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkMain.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkReporter.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkReporter.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkResult.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkResult.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkRunner.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkRunner.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkScenario.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/BenchmarkScenario.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/LatencyHistogram.java`](../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/LatencyHistogram.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`hyperraft-benchmark/src/test/java/io/hyperraft/benchmark/BenchmarkPlatformTest.java`](../../hyperraft-benchmark/src/test/java/io/hyperraft/benchmark/BenchmarkPlatformTest.java) | Reviewed ownership and contracts; full framework/build tests plus final case-boundary regression |
| [`scripts/benchmark/baseline_ref.py`](../../scripts/benchmark/baseline_ref.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/benchmark/benchmark.py`](../../scripts/benchmark/benchmark.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/benchmark/execution.py`](../../scripts/benchmark/execution.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/benchmark/plan.py`](../../scripts/benchmark/plan.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/benchmark/reporting.py`](../../scripts/benchmark/reporting.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/benchmark/test_platform.py`](../../scripts/benchmark/test_platform.py) | Planning, process lifecycle and evidence policy; 19 synthetic regression tests PASS |
| [`scripts/generate_gate_results.py`](../../scripts/generate_gate_results.py) | Gate evidence and fail-closed exit; 6 parser tests PASS |
| [`scripts/test_generate_gate_results.py`](../../scripts/test_generate_gate_results.py) | Gate evidence and fail-closed exit; 6 parser tests PASS |
| [`docs/testing/gate-results.md`](../testing/gate-results.md) | Regenerated from verified full and final targeted XML; 153 current gates PASS |
| [`hyperraft-transport/pom.xml`](../../hyperraft-transport/pom.xml) | Synchronize Jackson Databind compile dependency with the current Gradle contract; parity verification |
| [`hyperraft-integration-test/pom.xml`](../../hyperraft-integration-test/pom.xml) | Synchronize Control App test dependency for actual process acceptance; parity verification |
| [`docs/RELEASE.md`](../RELEASE.md) | Explain the two dependency edges and preserve offline rehearsal versus publication boundaries |
| [`hyperraft-integration-test/src/test/java/io/hyperraft/integration/LeadershipControlAeronTest.java`](../../hyperraft-integration-test/src/test/java/io/hyperraft/integration/LeadershipControlAeronTest.java) | Readiness precondition uses the actual immutable Admin publication; original assertions and budgets retained |
| [`docs/05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md`](../05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md) | Record the live-role/sample boundary and unchanged fresh-quorum semantics |

## Retained evidence

Raw build logs and JUnit XML are ZIP archives so original bytes are preserved.
Source fingerprints, synthetic test logs, plans, metadata and document checks are
retained individually; `artifact-sha256.json` records their content hashes.

- [`cli-environment.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/cli-environment.json)
- [`final-platform-tests-raw.zip`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/final-platform-tests-raw.zip)
- [`final-platform-tests.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/final-platform-tests.json)
- [`final-validation-inputs.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/final-validation-inputs.json)
- [`follow-up-input-changes.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/follow-up-input-changes.json)
- [`full-build-inputs.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/full-build-inputs.json)
- [`full-build-raw.zip`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/full-build-raw.zip)
- [`full-build-tests.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/full-build-tests.json)
- [`gate-parser-tests.log`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/gate-parser-tests.log)
- [`mermaid-results.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/mermaid-results.json)
- [`plan-nightly.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/plan-nightly.json)
- [`plan-quick.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/plan-quick.json)
- [`plan-release.json`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/plan-release.json)
- [`platform-043.svg`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/platform-043.svg)
- [`platform-044.svg`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/platform-044.svg)
- [`python-tests.log`](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/python-tests.log)
- [Document links](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/docs-links.json)
- [Artifact checksums](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/artifact-sha256.json)

## Upstream build compatibility verification

After integrating main `e450c4a`, `./mvnw -B -ntp test-compile` passed for all
17 reactor entries (including the parent). This compiles tests; it is not a full
test execution. Maven then executed `ControlArchitectureTest`: 2 tests, no
failures/errors/skips. Publication policy tests passed 14/14 and metadata/direct
dependency parity passed. The final full merged-tree CI results remain separate.

- [Integration checks and build-input hashes](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/upstream-integration-checks.json)
- [Raw Maven compile/test and policy logs](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/upstream-integration-raw.zip)

## CI sampling-readiness regression

At `1817a19`, standalone Gradle, Maven and the offline signed rehearsal passed;
Maven and rehearsal each executed 606 tests including 185 integration, with zero
failures/errors/skips. The opt-in quick verification exposed two parameterized
LeadershipControlAeronTest failures before PREPARED (`NO_QUORUM_EVIDENCE`, no
Start). The test waited for a live role but not the asynchronously published
Admin routing sample. The corrected setup awaits the same-term Leader sample
before creating its sole intent; fresh quorum confirmation still occurs in the
real Control/Runtime path. Production logic, deadlines and outcome assertions
are unchanged. Both cases passed under Gradle and Maven after the fix.

The failed quick artifact contained no previous gate report, validating B-09's
failure-path isolation. Final whole-tree CI is rerun on the subsequent test fix;
the prior failed run is retained, not relabelled as passing.

- [Failure and targeted verification metadata](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/leadership-readiness-regression.json)
- [Original failed XML and final Gradle/Maven test evidence](../../hyperraft-benchmark/evidence/2026-10-24-platform-completion/leadership-readiness-regression.zip)

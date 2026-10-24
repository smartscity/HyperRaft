# Core model re-audit evidence — 2026-10-24

Base: `d5a99c1`. This directory records the current re-audit, separately from the
[previous delivery](../2026-10-24-core-model/README.md).
See the [code/design consistency report](../../../engineering/Core-Domain-Model-Reaudit-2026-10-24.md)
for findings, changed files, ownership and limits.

## Executions

- [Before-fix regressions](regressions-before.log): five new negative tests, five expected failures.
- [Targeted Runtime](targeted-runtime.log): four test classes, 44 passed, zero failures/errors/skips.
- [Targeted real Aeron install](snapshot-aeron.log): one new integration method passed.
- [First full attempt](clean-build-first-attempt.log): FAILED, 185 integration tests / one failure;
  [original JUnit](snapshot-fault-first-attempt.xml) records the timeout.
- [Deterministic partial-session regression](stale-session-before.log): one expected failure;
  [node state and stack](stale-session-before.xml) show term-2 leadership with a stalled old receive session.
- [Snapshot fault suite after the lifecycle fix](snapshot-suite.log): 7/7 passed.
- [Final clean build](clean-build.log): PASS in 16m 29s; [JUnit summary](test-results.json): 591 tests, 185 integration, zero failures/errors/skips.
  [Gates](gate-results.json): ACTIVE 131/131, ARCHITECTURE 22/22, MISSING_TEST 0.
  [Task files](task-files.json) lists all 49 changed files and their verification.
- [Gate parser](gate-parser.log): five tests passed.
- [Model scan](model-scan.json): no legacy Core membership types or Markdown definitions.
- [Internal links](links.json): PASS. [Mermaid rendering](mermaid-results.json): 42/42 PASS.

Java 21: `JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/current`.
Gradle commands use `--offline --no-daemon --console=plain`.
Targeted Runtime command: `./gradlew :hyperraft-runtime:test --tests '*ReplicaElectionTest'
--tests '*ReplicaElectionPersistenceTest' --tests '*ReplicaRecoveryTest' --tests '*MembershipLogTest'`.
Targeted Aeron command: `./gradlew :hyperraft-integration-test:test
--tests '*SnapshotFaultAcceptanceTest.matchingLogRejectsWrongSnapshotMembershipBeforePublicationThenRetries'`.
The before-fix command selects only the two durable-vote owner tests, inherited-Joint
barrier test, and two inconsistent-checkpoint startup tests listed in the report.
Stored log text normalizes only trailing whitespace and blank lines at EOF.

## Source and evidence boundaries

The final build executes `./gradlew clean build` in an isolated `git archive d5a99c1`
copy with only this task's code/tests overlaid. Existing unrelated Benchmark-platform
and `Registry.java` changes are excluded. The [source manifest](source-snapshot.json)
records 849 non-Benchmark module/resource/build files and their SHA-256 values.
The final verification compares both the build copy and proposed commit sources with
these fingerprints. The manifest also records the two source hashes changed after
the first failed build, so that failure is not attributed to the final correction.
Included unchanged MGT files do not imply a new MGT test execution.

The three-node Snapshot regression uses real Server instances, file storage and Aeron
transport in one JVM. It is not cross-machine E2E. The inherited-Joint test uses real
Replica dispatch and file storage with controlled peer messages and I/O completions.
No new performance measurement or protocol proof is claimed. Benchmark **NOT_RUN**;
no optional Benchmark compilation or test command was requested in this re-audit.

## Documentation verification

Commands:

- `python3 scripts/validate_design_docs.py --output /tmp/hyperraft-reaudit-docs`
- `node scripts/render_design_mermaid.cjs <mermaid-input.json>
  <local Mermaid 11.12.0 bundle> <local Playwright package> <rendered-directory>`
- `python3 scripts/test_generate_gate_results.py`
- `python3 scripts/generate_gate_results.py --reports-root <isolated-build-directory>
  --build <verified-build-result>`

The final link check covers both the proposed commit copy and the entire workspace;
the workspace also contains an unrelated, uncommitted Benchmark-platform Markdown file.
Rendering uses installed Chrome and cached libraries, without dependency/lockfile changes.
The per-diagram results include all source positions, PASS/FAIL and nonempty SVG bounds;
numbered SVG paths refer to the temporary rendering directory. The three changed diagrams
are preserved here and visually inspected:

- [Replica role](replica-role.svg) / [PNG](replica-role.png)
- [Local recovery](local-recovery.svg) / [PNG](local-recovery.png)
- [Snapshot installation](snapshot-install.svg) / [PNG](snapshot-install.png)

The role diagram's labels were shortened after visual inspection found overlap; its
prose retains the complete persistence, quorum, term, leader-contact and retry rules.

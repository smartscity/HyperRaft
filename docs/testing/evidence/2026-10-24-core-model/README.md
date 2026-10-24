# Core model validation evidence — 2026-10-24

This directory records this task's executions against the code snapshot in
[source-snapshot.json](source-snapshot.json), based on `272c289`. It is not a
new performance baseline. See the [consistency report](../../../engineering/Core-Domain-Model-Consistency-2026-10-24.md)
for acceptance results, API migration, scope and limitations.

## Results

- [Full clean build](clean-build.log): PASS, 15m 14s, 89 executed tasks.
- [JUnit summary and 15 new methods](test-results.json): 582 tests, including 184 integration;
  0 failures, 0 errors, 0 skipped. Only test tasks present in this clean-build log are counted.
  Pre-existing optional Benchmark XML (16 tests) is excluded.
- [Gate results](gate-results.json): ACTIVE 131/131, ARCHITECTURE 22/22, MISSING_TEST 0.
- [Optional Benchmark source compile](benchmark-compile-only.log): PASS, 14s; no execution.
- [Internal links](links.json) and [Mermaid rendering](mermaid-results.json): PASS.
- [Task-owned files](task-files.json) excludes unrelated worktree edits.

Stored log text only normalizes trailing whitespace and blank lines at EOF; test
output and outcomes are unchanged.

## Commands and provenance

Java: local JDK 21 via `JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/current`.
Gradle uses the repository wrapper with `--offline --no-daemon --console=plain`.

- Full validation: `./gradlew clean build`. The optional Benchmark project is excluded.
- Targeted validation: compile all enabled Java/test sources and run Core, Consensus,
  Runtime, Storage and Replication tests; see [targeted log](targeted-tests.log).
- The regression test first failed against the old learner-inclusive quorum denominator:
  [before log](quorum-before.log). That failure is intentional baseline evidence.
- MGT: `node node_modules/vitest/vitest.mjs run` and TypeScript `tsc --noEmit` in
  `hyperraft-mgt`; [unit results](mgt-tests.log), [typecheck stdout](mgt-typecheck.log).
  Successful TypeScript checking produces an empty stdout file. No browser journey is claimed.
- Gate parser: `python3 scripts/test_generate_gate_results.py`;
  [five regression results](gate-parser.log).
- Gate report: `python3 scripts/generate_gate_results.py --reports-root
  /tmp/hyperraft-clean-build-reports --build <verified-result>`, using copied XML
  only from the final clean-build test tasks.
- Optional source compile: `./gradlew -PincludeBenchmark=true :hyperraft-benchmark:compileJava`
  with the same offline flags; no Benchmark task or test task runs.
- Links: `python3 scripts/validate_design_docs.py --output /tmp/hyperraft-doc-validation`.
- Rendering: `node scripts/render_design_mermaid.cjs <mermaid-input.json>
  <mermaid-11.12.0/dist/mermaid.min.js> <local-playwright-package> <output-dir>`.
  Uses installed Chrome, local Playwright, and the official npm Mermaid 11.12.0 bundle.
  No JavaScript dependency or lockfile was changed for document rendering.

[Per-diagram results](mermaid-results.json) retain source file, line and nonempty SVG bounds
for every Mermaid block. All diagrams were rendered. The three changed domain/role diagrams
were also visually inspected and are retained in both SVG and PNG:

- [Core relationships](core-domain.svg) / [PNG](core-domain.png)
- [Detailed domain model](detailed-domain.svg) / [PNG](detailed-domain.png)
- [Replica role lifecycle](replica-role.svg) / [PNG](replica-role.png)

[Model scan](model-scan.json) records removal of legacy Java types/references and old
Markdown type definitions. Natural-language “Membership” remains the domain term;
historical deletion/migration explanations are not duplicate active definitions.

## Snapshot boundary and unrelated work

The full build compiled the original `Registry.java` lambda before another task changed
it to a method reference. The compiled synthetic `lambda$new$1(String)` confirms that
source boundary; that unrelated edit is preserved and excluded from this commit.
The source manifest therefore records HEAD bytes for that file, and current task bytes
for all changed production/test files. Existing Benchmark platform work is also excluded.
Optional Benchmark compilation is recorded separately; Benchmark execution is **NOT_RUN**.

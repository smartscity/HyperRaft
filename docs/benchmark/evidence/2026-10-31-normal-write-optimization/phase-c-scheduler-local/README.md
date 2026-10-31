# Phase C scheduling candidate correctness

The fair ingress/replication scheduling trial passed a full Java 21 clean build
in 24m50s: 725 standard tests, zero failures/errors, two opt-in skips; three
separate native timeline tests passed without skips. Integration 198, Runtime
133 and Storage 59 passed. Gate evaluation: 131 ACTIVE and 22 ARCHITECTURE,
153/153 PASS, zero missing. Offline Python: 69 passed.

Command (isolated build outputs, no source changes by the init script):

```sh
./gradlew -I /tmp/hyperraft-phase-b-builddir.gradle -PincludeBenchmark=true \
  clean build :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:installDist \
  --no-daemon --console=plain
python3 -B scripts/benchmark/normal_stage_analysis.py \
  --fixtures hyperraft-benchmark/build/normal-stage-fixtures
```

The init script redirects project build directories to
`/tmp/hyperraft-phase-b-build/<project-name>`; native fixtures keep their existing
project-relative `hyperraft-benchmark/build/normal-stage-fixtures` output.
`reviewed-source.json` hashes the Java source snapshot and `binaries.json` hashes
the resulting distribution. Raw JUnit archive identity, per-file XML identities,
selected XML, command logs, fixed-work JFR/JSONL and gate results are retained.
Native fixture timings are correctness evidence, not performance estimates.

The scheduling regression passes with this candidate and deliberately fails with
the restored 9942c13 Agent at the catch-up-before-draining assertion. That negative
control and the first clean-build native port BindException are in `prior-checks`;
neither is relabelled PASS. After the scoped port-reservation repair, all five
native startup tests and three explicit timeline tests passed, followed by the
successful clean build above. Ordinary recording regression tests may emit native
signal diagnostics; these are archived outside Git under benchmark-results and
are not timed-comparison evidence. Strict stage-only fixture validation passed.

Both native engines have 128/128 correlated requests and exact verified history.
The HyperRaft replication fixture has balanced APPEND/COMMIT/READ slots, no UNKNOWN
slot type, and complete two-peer prepare/track coverage. See replication-gates.json
inside the HyperRaft fixture. No local timed benchmark was run.

Benchmark: unchanged-runtime diagnostic Actions 41179560531 COMPLETE; this
scheduling candidate's same-runner comparison is NOT_RUN at this checkpoint.
No durability, wire, public API, inflight capacity or success boundary changes.

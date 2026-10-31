# Phase B local correctness evidence

Java 21.0.12+1.1-tem; clean isolated build completed in 25m 23s:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
./gradlew -I /tmp/hyperraft-phase-b-builddir.gradle -PincludeBenchmark=true \
clean build :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:installDist \
--no-daemon --console=plain
```

The init script redirects each project's build directory to
`/tmp/hyperraft-phase-b-build/<project-name>`. The existing NormalStageTest fixture
path is relative to its project (`hyperraft-benchmark/build/normal-stage-fixtures`),
so retained fixtures were copied from that actual path after re-correlation.

- Standard `test` tasks: 723 reported, 0 failures/errors, 2 skipped opt-in diagnostic
  methods. The separate `normalStageTest` task ran all 3 tests, 0 skipped.
- Integration: 198; Runtime: 132; Storage: 59. All passed.
- Current gates: 131 ACTIVE_GATE + 22 ARCHITECTURE_GATE passed; MISSING_TEST 0.
- Offline Python: 64 passed. Markdown: 1,298 local links checked, no errors.
- Both native fixed-work timelines correlate 128/128 requests. Candidate Leader
  Apply: 128 logical reads, 128 inferred hits, zero Segment.readRange calls.
  These are probe/correctness fixtures, **not local timed benchmark results**.
- Cold-reopen / warm-read / eviction fixture passed inside normalStageTest.
- Reviewed source hashes remained unchanged through verification. Binary hashes
  identify the actual local distribution; remote benchmark binaries are recorded
  separately and must not inherit local timing claims.

`tests.json` records module counts and SHA256 of every JUnit XML. Complete XML ZIP:
`benchmark-results/normal-write-optimization/phase-b-local/junit-xml.zip` (ignored
local archive), SHA256
`948379335b08c0781f731b001f9f02b01ad272181938731b083d5257a265b164`.
The three explicit diagnostic test XML and fixed-work raw JFR/JSONL are retained
here. Native thread-pool dumps from ordinary correctness tests are archived in
ignored `benchmark-results/normal-write-optimization/baseline-correctness-native-logs/`;
these tests were not timed samples. Timed comparisons still reject such dumps.

Architecture review: cohesive bounded Storage cache, unchanged durable publication,
no new protocol state/worker/API/format, safe fallback/poisoning/invalidation.
See the owning storage design and staged implementation ledger. Gate/test PASS is
not a proof of every possible Raft execution or machine-power-loss condition.

Phase B timed performance: NOT_RUN at this candidate commit; retention undecided.

`build.log.gz` preserves the verbatim build output (decompressed SHA256 6bd627d63b41c2fc0a00366cdd171cb5ed296540e2aebca0dbd2da24efe27345).

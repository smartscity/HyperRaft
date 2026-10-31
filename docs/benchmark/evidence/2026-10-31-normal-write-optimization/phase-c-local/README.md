# Phase C diagnostic correctness evidence

This is fixed-work correctness evidence, **not a local timed benchmark**.
Runtime replication/storage ownership and protocol behavior are unchanged from
Phase B; only opt-in benchmark advice and offline reconstruction were added.

Java 21, reused isolated Gradle build directories:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
./gradlew -I /tmp/hyperraft-phase-b-builddir.gradle -PincludeBenchmark=true \
  :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:installDist \
  --no-daemon --console=plain
# PASS, 50 seconds, 3 tests, no failures/errors/skips.

JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
./gradlew -I /tmp/hyperraft-phase-b-builddir.gradle -PincludeBenchmark=true \
  :hyperraft-benchmark:build --no-daemon --console=plain
# PASS, 5m 54s; 59 standard tests, 0 failures/errors, 2 opt-in skips.

python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
# 68 tests PASS.
```

The init script maps each project's build directory to
`/tmp/hyperraft-phase-b-build/<project-name>`; it changes no source or test semantics.
The normal-stage fixture intentionally retains its existing project-relative
`hyperraft-benchmark/build/normal-stage-fixtures` destination.
This incremental benchmark-module build is not a new repository clean build.
The last full clean runtime/correctness build remains candidate 5e10100.

Native fixtures correlate all 128 requests per engine and verify identical
account history and replica state. New HyperRaft checks prove both peers' append
opportunities (256 entry opportunities), actual track and ADVANCED ACK events,
storage submit/complete events and replication-read events, with no failed probe.
Offline reconstruction of this fixture yields 20 balanced Leader slots: 6 append,
6 commit and 8 reads, with no boundary-censored slot. These counts are observations
of this fixture, not fixed production batching guarantees. Fixture durations are
not used as performance results.

Four new offline tests cover storage callback-submit ordering, boundary censoring
versus interior event loss, stale ACK/retry identity and empty-probe replacement.
The reducer also requires complete per-peer tracked coverage before verification.
It clips occupancy and event counters to first request admission through final
observed completion, retaining explicit boundary cases. Post-I/O owner-return
intersections are nested in storage slots, not additional independent costs.

`source.json` identifies reviewed benchmark Java/Gradle inputs; `tests.json`, raw
JUnit results, compressed command logs and native JFR/JSONL fixtures are retained.
Ordinary benchmark-module regression tests exercise the pre-existing general JFR
profile and can produce native signal diagnostic dumps. Those are archived at
`benchmark-results/normal-write-optimization/phase-c-local-native-logs/` and are
not performance evidence. The opt-in normal-stage fixture uses the separate
stage-only recording contract, verified to exclude SIGUSR2 handler events.

Timed gate diagnosis: NOT_RUN at this evidence checkpoint. No peer-window,
force, scheduling, public API, wire or durable-format change is accepted by it.

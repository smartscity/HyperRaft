# Test architecture

Source order: Raft safety and semantics → pinned JRaft scenario evidence → pinned Aeron transport behavior → HyperRaft's stated architecture goals. [Reference sources](reference-sources.md), [inventory](reference-test-inventory.md), and [executed gate results](gate-results.md) are the traceability entry points.

Gate states describe obligations, not results: `ACTIVE_GATE` is an implemented capability requiring a passing executable test; `FUTURE_GATE` is a complete scenario specification without a disabled JUnit test; `ARCHITECTURE_GATE` checks ownership/dependencies/resources; `PERFORMANCE_GATE` is deferred and excluded from this rebuild. A gate is passing only when its listed executable test was actually run successfully.

The test layers are protocol acceptance, Aeron discipline, architecture, and future performance. Protocol acceptance uses a test-only `RaftClusterHarness` vocabulary and business state machines. Real Aeron acceptance remains mandatory. Deterministic faults will use a separate test adapter when transport interception exists; the current stop/restart fault mode does not claim to simulate delay, duplication, or reorder.

Execution tiers: `./gradlew test -x :hyperraft-integration-test:test` runs unit tests and the fast module boundary check; `./gradlew :hyperraft-integration-test:test` runs real Aeron integration acceptance; `./gradlew clean build` runs both tiers. The future seeded fault suite will be separate. The benchmark module is excluded from normal settings and is not part of this work.

Current gate failures must be reported with expected behavior, actual behavior, reference, and reproduction. Keep acceptance expectations intact; confirmed production gaps are repaired under the Architecture Constitution. `gate-results.md` is generated from the inventory, a reviewed coverage file, and Gradle JUnit XML.

After a full build, regenerate the matrix with `python3 scripts/generate_gate_results.py --build 'PASS: ./gradlew clean build'`. When Gradle writes module results under a separate root, pass `--reports-root /path/to/root`; the generator accepts both standard `module/build/test-results` and isolated `module/test-results` layouts. The coverage review in `gate-coverage-review.json` records Gates whose mapped tests run but do not yet prove the full requirement.

# Test architecture

Source order: Raft safety and semantics → pinned JRaft scenario evidence → pinned Aeron transport behavior → HyperRaft's stated architecture goals. [Reference sources](reference-sources.md), [inventory](reference-test-inventory.md), and [executed gate results](gate-results.md) are the traceability entry points.

Gate states describe obligations, not results: `ACTIVE_GATE` is an implemented capability requiring a passing executable test; `FUTURE_GATE` is a complete scenario specification without a disabled JUnit test; `ARCHITECTURE_GATE` checks ownership/dependencies/resources; `PERFORMANCE_GATE` is deferred and excluded from this rebuild. A gate is passing only when its listed executable test was actually run successfully.

The test layers are protocol acceptance, Aeron discipline, architecture, and future performance. Protocol acceptance uses a test-only `RaftClusterHarness` vocabulary and business state machines. Real Aeron acceptance remains mandatory. `FaultNetwork` wraps real Aeron peer delivery to inject bounded delay, duplication, drops, partitions, and one-shot send backpressure for Snapshot scenarios; the underlying transport remains real Aeron.

Execution tiers: `./gradlew test -x :hyperraft-integration-test:test` runs unit tests and the fast module boundary check; `./gradlew :hyperraft-integration-test:test` runs real Aeron integration acceptance and fault cases; `./gradlew clean build` runs both tiers. The benchmark module is excluded from normal settings and is not part of this work.

Current gate failures must be reported with expected behavior, actual behavior, reference, and reproduction. Keep acceptance expectations intact; confirmed production gaps are repaired under the Architecture Constitution. `gate-results.md` is generated from the inventory, a reviewed coverage file, and Gradle JUnit XML.

After a full build, regenerate the matrix with `python3 scripts/generate_gate_results.py --build 'PASS: ./gradlew clean build'`. When Gradle writes module results under a separate root, pass `--reports-root /path/to/root`; the generator accepts both standard `module/build/test-results` and isolated `module/test-results` layouts. The coverage review in `gate-coverage-review.json` records Gates whose mapped tests run but do not yet prove the full requirement.

The report resolves only methods referenced by Current Gates. Unmapped
parameterized display names may repeat; ambiguous mapped methods still fail
report generation. Missing, failed and skipped mapped tests cannot become PASS.
Verify this evidence boundary with
`python3 -B -m unittest discover -s scripts -p test_generate_gate_results.py -v`.
Gate totals and the full build's test totals remain separate measures.

The module graph guard is included in HR-ARCH-005. It reads the canonical
Package Map and Gradle declarations, including test fixture edges. Those
files are declared test inputs so an incremental build cannot silently reuse
a pass after their change.

## Operations acceptance

The normal Java suite exercises the production TLS Control listener with an
ephemeral localhost certificate and explicit trust. For the separate full
MGT proxy path, first build the Console, then run:

```sh
./gradlew :hyperraft-integration-test:operationsAcceptance -PmgtNode=/absolute/path/to/node --offline --no-daemon -PincludeBenchmark=false
python3 deploy/grafana/validate_dashboards.py --promtool /path/to/promtool
promtool check config deploy/prometheus/prometheus.yml.example
promtool test rules deploy/prometheus/tests/rules.test.yml
```

The separate task requires Node, keeps its JUnit results in
`hyperraft-integration-test/build/test-results/operationsAcceptance`, and
retains six actual scrape samples in that module's `build/operations-acceptance`.
It does not replace or overwrite ordinary test evidence. The scenario covers
authenticated HTTPS, MGT deep links, leadership, membership, Snapshot,
drain/rebalance and observation withdrawal; it closes its child process and
all temporary Cluster/Control resources. This is finite correctness acceptance,
not a benchmark or a browser rendering/load test. The
[closeout report](../engineering/v1.0-Acceptance-2026-10-17.md) records results.

# Engineering audit evidence — 2026-10-24

Owning report: [Engineering quality audit](../../../engineering/Engineering-Quality-Audit-2026-10-24.md).

- `regressions-before.json`: six observed regression failures against production baseline `c71bf11`, before production edits. These are correctness/work-budget assertions, not Benchmark measurements.
- `validation.json`: final clean-build command, environment, per-module JUnit counts and source-drift check.
- `clean-build.log`: final Gradle output with trailing whitespace removed; Benchmark is excluded by `-PincludeBenchmark=false`.
- `test-cases.json`: each JUnit test method and result from that clean build.
- `junit/`: raw XML for the ten directly relevant regression/acceptance classes, including the forced Leader death business history in system output.
- `counter-history.txt`: actual fixed-seed RPC history and fault evidence from `LinearizableHistoryAcceptanceTest`.
- `build-inputs-sha256.json`: SHA-256 of the 759 production/test/resource/build inputs captured before the final clean build and checked again afterward. It excludes the opt-in Benchmark module and the unchanged web frontend.

Gate results are rendered from those same module XML reports into
[gate-results.md](../../gate-results.md). The five Gate-parser regression tests
separately verify that missing, skipped, duplicate and failed mapped evidence
cannot silently become PASS.

The forced-process tests use real local JVMs, UDP and durable files. They do not
claim multi-machine or host-power-loss coverage. Fixed seeds do not make OS
thread scheduling deterministic; the recorded invocation/response history is
the actual witness checked by the independent bounded counter model.

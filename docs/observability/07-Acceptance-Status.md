# Observability acceptance status

This records the verified implementation boundary for the Observability phase.
The [Metric Catalog](../../hyperraft-observability/src/main/resources/metric-catalog.json)
owns metric identity and dimensions; [emission coverage](02-Metric-Model.md#emission-coverage)
records the production owners.

## Current mainline closeout

The [2026-10-17 acceptance report](../engineering/v1.0-Acceptance-2026-10-17.md)
records combined-mainline regression, production TLS/MGT-to-Aeron operations,
real scrape validation, dashboard expression parsing and Prometheus rule
behavior. All-failed traffic with no SUCCESS series now produces 0%
availability; idle traffic still has no value. The approved exceptions below
remain unchanged. Technical acceptance does not approve Architecture Freeze.

## Historical verification on 2026-10-13 (Asia/Singapore)

| Check | Result | Evidence |
| --- | --- | --- |
| Isolated clean offline build | PASS | `./gradlew clean build --offline --no-daemon`: 83 tasks, 77 executed, 6 up-to-date. |
| JUnit reports | PASS | 91 suites, 388 tests, 0 failures, 0 errors, 0 skipped. |
| Existing Current Gates | PASS | [Generated Gate report](../testing/gate-results.md): 153/153 PASS. |
| Grafana JSON and catalog references | PASS | `python3 deploy/grafana/validate_dashboards.py`: 10 dashboards, 80 panels. |
| Recording and alert rule YAML syntax | PASS | Both rule files parsed with Ruby's YAML loader. `promtool` was unavailable, so PromQL was not independently parsed. |
| Real Aeron/exporter path | PASS | `ObservabilityAeronAcceptanceTest` exercises leader write, Aeron traffic, snapshot capture, and restart recovery through the scrape endpoint. |
| Benchmark | NOT RUN | The phase forbids benchmarks. |

The Server-local exporter now observes bounded Replica, ReadIndex, write,
query, administration, RPC, peer transport, shared executor, and State mailbox
queues. Owner-driven families publish admission, drain, rejection, depth,
capacity, and lifetime high watermark. Shared executor and State mailbox high
watermarks are the largest **sampled** depths and may miss a short spike.
Metric registration is fixed and label bounded; scraping does not inspect
storage files or alter protocol state. A static catalog-to-production-source
reference check found only the nine approved reserved identities below.

## Approved scope exceptions

The user approved these exceptions before the completion Gate:

| Boundary | Current status |
| --- | --- |
| Rebalance metrics | Four catalog identities remain reserved because Rebalance runs in an independent Control Plane process without the Server-local exporter. |
| Sink metrics | Five catalog identities remain reserved because this repository has no real-time or async Sink runtime. The Sink dashboard explains unavailable data. |
| Independent process endpoints | Client and Control Plane queue metrics are outside the Server-local export boundary for this phase. |

Reserved identities are absent from a scrape; they do not represent zero
activity. The exceptions do not authorize an unrelated Sink runtime or
independent exporter in this phase. The clean build and mapped Gates show no
observed regression; they do not prove Raft correctness in every execution.

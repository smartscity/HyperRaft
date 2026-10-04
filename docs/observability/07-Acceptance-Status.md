# Observability acceptance status

This is the measured status of the current implementation, not a replacement for
the phase's Definition of Done. The [Metric Catalog](../../hyperraft-observability/src/main/resources/metric-catalog.json)
owns metric identity and dimensions; [emission coverage](02-Metric-Model.md#emission-coverage)
records which catalog identities have a live owner.

## Verified on 2026-10-04

| Check | Result | Evidence |
| --- | --- | --- |
| Clean offline build | PASS | `./gradlew clean build --offline --no-daemon`: 83 tasks executed, 0 failures after the queue hook and queue observation composition changes. |
| JUnit reports | PASS | 88 suites, 397 tests, 0 failures, 0 errors, 0 skipped. |
| Existing Current Gates | PASS | [Generated Gate report](../testing/gate-results.md): 153/153 PASS. |
| Grafana JSON and catalog references | PASS | `python3 deploy/grafana/validate_dashboards.py`: 10 dashboards, 80 panels. |
| Recording and alert rule YAML syntax | PASS | Both rule files parsed with Ruby's YAML loader. PromQL was not checked by `promtool`, which is unavailable locally. |
| Real Aeron/exporter path | PASS | `ObservabilityAeronAcceptanceTest` covers leader write and Aeron traffic, snapshot capture, and restart recovery through the scrape endpoint. |
| Benchmark | NOT RUN | The phase forbids benchmarks. |

## Remaining acceptance gaps

The catalog currently has 21 reserved identities without a production emitter.
Twelve need an exact owner hook or aggregate lifecycle. Four concern Rebalance,
which runs in a separate Control Plane process without a local exporter. Five
concern Sink, for which no runtime exists. The [emission coverage table](02-Metric-Model.md#emission-coverage)
lists each identity. Reserved identities are absent from a scrape; they do not
mean zero activity.

Replica inbox, ReadIndex ingress, and peer-send queues, four Server executor
queues, and the aggregate State mailboxes expose bounded depth and capacity.
The three per-Replica queue families also report rejection and lifetime high
watermark.
Other server queue/admission owners and independent Client/Control Plane queues
do not yet expose the full requested depth, capacity, high watermark, and
rejection family. Thus the phase's literal “all bounded queues observable” Gate
is **not yet PASS**. The missing Sink owner also prevents a literal claim that
Sink metrics are implemented, although the phase permits an empty dashboard
when Sink is absent.

There is no demonstrated protocol or durability failure in these gaps. They
block a truthful claim of full Observability Definition of Done and require an
explicit scope decision or additional implementation before a completion tag.

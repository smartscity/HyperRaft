# SLI, alerts, dashboards, and runbooks

The Prometheus example in `deploy/prometheus/` enables the recording and
alert rules. The Grafana directory holds ten importable JSON dashboards and
a validator. These are deployment examples: configure scrape targets,
network policy, retention, and alert routing for each environment.

Write availability is the rate of server responses with
`operation="WRITE",result="SUCCESS"` divided by all terminal WRITE
responses. Read availability similarly uses `QUERY_LOCAL` and
`QUERY_LINEARIZABLE`, with separate recording rules. The server response
boundary excludes client-side retry and transport loss after send. The P95
and P99 latency series derive from the matching Prometheus histogram buckets.
Windows without terminal responses have no availability value rather than a
misleading zero. These are service indicators, not a claim of a measured
production SLO.

When terminal requests exist but no success series has been emitted, the
numerator is explicitly zero for those observed Cluster/Node labels. All-failed
traffic therefore yields 0% availability. This does not create series for
absent capabilities or idle/no-traffic nodes.

Validate expressions and boundary behavior with the official Prometheus tool:

```sh
promtool check rules deploy/prometheus/rules/hyperraft-recording-rules.yml deploy/prometheus/rules/hyperraft-alerts.yml
promtool check config deploy/prometheus/prometheus.yml.example
promtool test rules deploy/prometheus/tests/rules.test.yml
```

The fixtures use the [Prometheus rule-test format](https://prometheus.io/docs/prometheus/latest/configuration/unit_testing_rules/)
and cover idle traffic, missing success series, mixed success/failure,
alert hold periods and recovery. They are deterministic correctness checks.

NoLeader uses a Group health value of 1 sustained for two minutes. Queue
pressure uses aggregated depth/capacity above 85% for five minutes.
Storage write P99 above 250 ms for ten minutes and Aeron error/proxy failure
growth for five minutes are illustrative alert thresholds. A single NAK or
transient election does not alert. Tune thresholds from real workload and
storage evidence; this phase did not run a benchmark.

## Runbooks

- **No leader:** inspect the Consensus dashboard for term changes and
  stepdowns, then check current Group diagnostics and quorum membership.
  Do not force leadership from a metrics value.
- **Queue pressure:** inspect Runtime/Queues for the exact queue label and
  depth/capacity trend. Check downstream storage or state lag before raising
  a bound; an accepted work item must still drain or be explicitly rejected.
- **Storage latency:** inspect Storage write P99 together with append rate and
  host disk health. `storage_write_duration_seconds` is whole append latency;
  `storage_force_duration_seconds` separately records owner-driven force timing.
- **Aeron faults:** inspect native errors, proxy failures, NAKs,
  retransmissions, and mapped bytes together. A native driver counter is not
  a HyperRaft protocol result. Confirm driver ownership before comparing
  multiple nodes on one host.
- **Snapshot/recovery:** compare Snapshot capture result/duration with
  Recovery result and Group boundary. A recovery failure prevents protocol
  startup; inspect the typed failure and durable files before retry.

Rules carry `runbook_url` annotations pointing to this document in the
repository. Operators can replace those links with an internal documentation
base without changing alert expressions.

# HyperRaft Grafana dashboards

Import the ten JSON files in `dashboards/`, or point Grafana file provisioning
at that directory. Select the Prometheus datasource through each dashboard's
`datasource` variable; no datasource UID is stored in these artifacts. Cluster,
node, and Group variables use the exported bounded identity labels.

The Overview leads to subsystem dashboards for Consensus, Replication,
Runtime/Queues, Storage, State/ReadIndex, Snapshot/Recovery, Transport/Aeron,
Sinks, and JVM/System. The Sink dashboard deliberately explains the current
gap: no sink delivery runtime is active in this phase, so an empty series must
not be interpreted as zero backlog.

The recording-rule panels require `deploy/prometheus/rules/hyperraft-recording-rules.yml`
to be loaded by Prometheus. Importing JSON does not install Prometheus rules.
The `hyperraft_group_health` panel uses 0 for stopped, 1 for degraded/failed,
and 2 for an active Group with a known leader. It is an operational signal,
not a Raft safety decision. JVM panels require the enabled Micrometer JVM
binders. A counter that has not observed an event may not yet have a time
series; an absent series is not proof of zero activity.

After editing `generate_dashboards.py`, regenerate and validate:

```sh
python3 deploy/grafana/generate_dashboards.py
python3 deploy/grafana/validate_dashboards.py
python3 deploy/grafana/validate_dashboards.py --promtool /path/to/promtool
```

The validator checks file presence, UID and panel uniqueness, templating,
datasource references, units, legends, catalog identities, production binding
references, selector labels, and histogram/rate use. It does not replace a
live Grafana import test or prove that a conditional source emitted a sample.
The optional promtool mode additionally parses every distinct panel expression
and variable selector after substituting the supported Grafana variables. It
does not execute Grafana's browser renderer or establish live data coverage.

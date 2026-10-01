# HyperRaft Observability

This document is the Source of Truth for metrics, Prometheus export,
diagnostics and Grafana-facing telemetry.

Observability is a platform capability, but it must not pollute the Raft
Hot Path.

## Design Principles

1.  Hot Path metric updates are bounded and allocation-free.
2.  Core protocol code does not depend directly on Prometheus or Grafana
    libraries.
3.  Metric identity is stable and low-cardinality.
4.  Export is separated from recording.
5.  Metrics expose protocol/runtime facts, not internal object graphs.
6.  Metrics must be sufficient to explain latency, lag, elections,
    durability, recovery and backpressure.

## Architecture

``` text
Raft / Runtime
    │
    ├── Counter
    ├── Gauge
    └── Histogram Recorder
            │
            ▼
      Metric Registry
            │
            ▼
   Prometheus Exporter
            │
            ▼
       Prometheus
            │
            ▼
         Grafana
```

The initial implementation may use preallocated primitive counters and
per-Agent histogram recorders.

Prometheus-specific formatting and HTTP exposure stay outside Core.

## Metric Types

### Counter

Monotonically increasing event count.

Examples: elections, retries, backpressure events, snapshot failures.

### Gauge

Current bounded state.

Examples: role, queue depth, commit lag, applied lag, disk bytes.

### Histogram

Latency/distribution measurement.

Latency recording uses preallocated recorder/histogram structures
suitable for low-allocation runtime paths.

## Labels

Allowed labels must be bounded.

Preferred dimensions:

``` text
cluster
node
group
agent
peer
result
operation
```

High-cardinality values such as requestId, command payload, exception
message, file path or arbitrary user text must never become metric
labels.

Group-level metrics are allowed where operationally necessary, but the
exporter must support disabling or aggregating them for very large Group
counts.

## Required Metrics

### Client / End-to-End

  -------------------------------------------------------------------------------------
  Metric                                Type                    Meaning
  ------------------------------------- ----------------------- -----------------------
  `hyperraft_request_total`             Counter                 requests by
                                                                operation/result

  `hyperraft_request_latency_seconds`   Histogram               submit/query end-to-end
                                                                latency

  `hyperraft_request_inflight`          Gauge                   current inflight
                                                                requests
  -------------------------------------------------------------------------------------

### Replica / Election

  -------------------------------------------------------------------------------------
  Metric                                Type                    Meaning
  ------------------------------------- ----------------------- -----------------------
  `hyperraft_replica_role`              Gauge                   encoded current role

  `hyperraft_term`                      Gauge                   current term

  `hyperraft_election_total`            Counter                 election
                                                                attempts/results

  `hyperraft_prevote_total`             Counter                 PreVote
                                                                attempts/results

  `hyperraft_leader_change_total`       Counter                 observed leader changes

  `hyperraft_leader_election_seconds`   Histogram               election completion
                                                                latency
  -------------------------------------------------------------------------------------

### Log Replication / Commit

  -------------------------------------------------------------------------------------
  Metric                                Type                    Meaning
  ------------------------------------- ----------------------- -----------------------
  `hyperraft_log_append_total`          Counter                 appended LogEntry count

  `hyperraft_log_append_bytes_total`    Counter                 appended logical bytes

  `hyperraft_replication_retry_total`   Counter                 replication
                                                                retries/backtracking

  `hyperraft_replica_match_index`       Gauge                   peer replication
                                                                progress

  `hyperraft_commit_index`              Gauge                   current commitIndex

  `hyperraft_commit_latency_seconds`    Histogram               proposal-to-commit
                                                                latency
  -------------------------------------------------------------------------------------

### State / Read

  ---------------------------------------------------------------------------------------
  Metric                                  Type                    Meaning
  --------------------------------------- ----------------------- -----------------------
  `hyperraft_applied_index`               Gauge                   current appliedIndex

  `hyperraft_apply_latency_seconds`       Histogram               committed-to-applied
                                                                  latency

  `hyperraft_readindex_total`             Counter                 ReadIndex path
                                                                  count/result

  `hyperraft_readindex_latency_seconds`   Histogram               ReadIndex latency

  `hyperraft_lease_read_total`            Counter                 Lease read count/result

  `hyperraft_query_latency_seconds`       Histogram               StateMachine query
                                                                  latency
  ---------------------------------------------------------------------------------------

### Storage / Durability

  --------------------------------------------------------------------------------------------
  Metric                                       Type                    Meaning
  -------------------------------------------- ----------------------- -----------------------
  `hyperraft_storage_append_latency_seconds`   Histogram               physical append latency

  `hyperraft_storage_fsync_latency_seconds`    Histogram               force/fsync latency

  `hyperraft_storage_bytes`                    Gauge                   current storage usage

  `hyperraft_storage_error_total`              Counter                 storage failures

  `hyperraft_log_segment_count`                Gauge                   active/retired Segment
                                                                       count
  --------------------------------------------------------------------------------------------

### Snapshot / Recovery

  ----------------------------------------------------------------------------------------
  Metric                                 Type                    Meaning
  -------------------------------------- ----------------------- -------------------------
  `hyperraft_snapshot_total`             Counter                 capture/persist/install
                                                                 result count

  `hyperraft_snapshot_capture_seconds`   Histogram               synchronous capture cost

  `hyperraft_snapshot_persist_seconds`   Histogram               persistence latency

  `hyperraft_snapshot_bytes`             Histogram/Gauge         snapshot size

  `hyperraft_recovery_seconds`           Histogram               recovery duration

  `hyperraft_replay_entries_total`       Counter                 replayed LogEntry count

  `hyperraft_recovery_error_total`       Counter                 recovery failures
  ----------------------------------------------------------------------------------------

### Agent / Queue / Backpressure

  --------------------------------------------------------------------------------
  Metric                           Type                    Meaning
  -------------------------------- ----------------------- -----------------------
  `hyperraft_agent_work_seconds`   Histogram               Agent duty-cycle/work
                                                           duration

  `hyperraft_queue_depth`          Gauge                   current queue depth

  `hyperraft_queue_capacity`       Gauge                   configured queue
                                                           capacity

  `hyperraft_backpressure_total`   Counter                 backpressure events by
                                                           channel

  `hyperraft_agent_idle_total`     Counter                 idle cycles/strategy
                                                           events
  --------------------------------------------------------------------------------

### Transport

  ------------------------------------------------------------------------------------------
  Metric                                     Type                    Meaning
  ------------------------------------------ ----------------------- -----------------------
  `hyperraft_transport_send_total`           Counter                 peer frames sent/result

  `hyperraft_transport_receive_total`        Counter                 peer frames
                                                                     received/result

  `hyperraft_transport_bytes_total`          Counter                 bytes by direction

  `hyperraft_transport_backpressure_total`   Counter                 transport backpressure

  `hyperraft_peer_disconnect_total`          Counter                 peer disconnects
  ------------------------------------------------------------------------------------------

### Discovery / Membership

  --------------------------------------------------------------------------------------
  Metric                                 Type                    Meaning
  -------------------------------------- ----------------------- -----------------------
  `hyperraft_discovery_resolve_total`    Counter                 NodeDiscovery
                                                                 resolutions/result

  `hyperraft_membership_change_total`    Counter                 membership
                                                                 operations/result

  `hyperraft_configuration_generation`   Gauge                   current configuration
                                                                 generation/version
  --------------------------------------------------------------------------------------

## Prometheus Export

Prometheus export is an adapter over the internal metric registry.

The exporter must:

-   expose stable metric names;
-   convert internal counters/gauges/histograms;
-   avoid blocking runtime Agents;
-   avoid scanning mutable runtime structures without a safe read model;
-   support scrape without changing protocol behavior.

Grafana dashboards consume Prometheus metrics and are not a dependency
of HyperRaft runtime.

## Diagnostics

Metrics answer "what is happening now".

Diagnostics must also support "why did this happen".

Planned diagnostic capabilities include:

-   inspect Log metadata and Segment health;
-   inspect Snapshot metadata/state summary;
-   replay a Snapshot + committed Log suffix offline;
-   print Group / Replica / Configuration state;
-   explain recovery selection;
-   export metric/counter snapshots.

Diagnostics are read-only by default.

Destructive disaster-recovery tools require a separate future design.

## Priority

Observability implementation is lower priority than Core correctness and
complete runtime functionality, but metric registration points must be
designed before production code freezes so Hot Path instrumentation does
not require architectural rewrites later.

## Replication / Commit / Apply Progress

| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_replica_match_index` | Gauge | Leader-known durable replication progress per peer |
| `hyperraft_commit_index` | Gauge | Local committed index |
| `hyperraft_applied_index` | Gauge | Local applied index |
| `hyperraft_commit_apply_lag` | Gauge | `commitIndex - appliedIndex` |
| `hyperraft_replication_commit_lag` | Gauge | Leader last index / peer matchIndex lag |

## Sink Metrics

| Metric | Type | Meaning |
|---|---|---|
| `hyperraft_realtime_sink_delivery_total` | Counter | Real-time Sink delivery result count |
| `hyperraft_realtime_sink_latency_seconds` | Histogram | Event handoff to downstream acknowledgement latency |
| `hyperraft_realtime_sink_cursor` | Gauge | Last acknowledged source index (ordinal exported separately if needed) |
| `hyperraft_async_sink_delivery_total` | Counter | Async Sink delivery result count |
| `hyperraft_async_sink_latency_seconds` | Histogram | Async downstream delivery latency |
| `hyperraft_sink_queue_depth` | Gauge | Bounded Sink queue depth |
| `hyperraft_sink_replay_total` | Counter | Replayed delivery count after retry/recovery |

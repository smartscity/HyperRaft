# Metric model and cardinality

The [JSON Metric Catalog](../../hyperraft-observability/src/main/resources/metric-catalog.json)
is the Source of Truth for metric identity, Prometheus name, kind, unit, help,
allowed label names, bounded values, tier, and histogram boundaries. The
`MetricId` enum mirrors its identities; the loader rejects any
mismatch. No arbitrary string metric names may be registered by production
components.

Every exported HyperRaft and JVM/process metric has `cluster_id` and
`node_id`, applied once at the registry boundary. Tier A has only fixed
bounded enum labels. Tier B has `group_id` on exactly eight gauges: term, role,
last log index, commit index, applied index, Snapshot boundary, maximum
replication lag, and derived Group health. The hard budget is 1024 active
Groups per registry, hence at most 8192 Tier B samples before Prometheus
histogram expansion. Registration beyond the budget suppresses Group series
and increments `hyperraft_metric_series_dropped_total{reason="CAPACITY"}`;
it never rejects Group creation. Group withdrawal unregisters all eight
series. Tier C peer/session/stream positions are diagnostics only.

Replica inbox queue gauges aggregate capacities and depths across all hosted
Groups using fixed queue names. Dynamic Group registration adds capacity, and
withdrawal removes it. Four shared Server executor queues and the aggregate
State Stripe mailboxes publish point-in-time depth and capacity through the
single node sampler using distinct fixed labels. `runtime_queue_high_watermark`
is the lifetime peak for Replica
inboxes, ReadIndex ingress, and deduplicated peer-send queues since this Server
started. A missing sample means the corresponding
component has not emitted it; it must not be interpreted as zero.

Counters end in `_total`; durations are seconds. Duration histograms use
explicit bucket policies from the catalog and expose Prometheus `_bucket`,
`_sum`, and `_count`. `hyperraft_snapshot_last_capture_size_bytes` is the
payload size of the most recently completed local capture. Counter bytes are
payload bytes where stated, not physical disk or Aeron wire bytes. The
fixed result/reason enums collapse arbitrary exception text into bounded
values. No request ID, operation ID, endpoint, payload, exception message,
peer ID, or Aeron session/stream position is a label.

### Emission coverage

Prometheus creates a series only when a component registers its handle.
Current live sources are Raft leader, stepdown, and vote reply transitions;
replication sends/receipts; bounded Replica inboxes, ReadIndex ingress, and
peer-send work;
ReadIndex requests and
quorum batches; client RPC outcomes; durable log append/truncation and physical
log file I/O; business apply and query; Snapshot capture and follower install;
recovery/replay; Group gauges; allowlisted Aeron driver system counters; peer
Transport sends, decoded inbound messages, pressure, and disconnect attempts;
Replica Agent cycle/failure signals; and Micrometer JVM binders.

The following catalog identities are reserved and currently have no production
registration. They must be treated as absent data, never as a zero value:

| Owner state | Reserved identities |
| --- | --- |
| Existing owners need a precise completion hook or aggregate lifecycle | `REPLICATION_FAILURES`, `STORAGE_CORRUPTION`, `STORAGE_BACKPRESSURE`, `MEMBERSHIP_CHANGES`, `LEADERSHIP_TRANSFERS`, `TRANSPORT_ADMIN_ACTION`, `CLIENT_INFLIGHT`, `STORAGE_SEGMENTS`, `STORAGE_ACTIVE_SEGMENT_BYTES`, `READ_INDEX_APPLY_WAIT`, `STATE_APPLY_BATCH_SIZE`, `MEMBERSHIP_JOINT_DURATION` |
| Rebalance runs in the independent Control Plane process; it has no Server-local exporter | `REBALANCE_OPERATIONS`, `REBALANCE_BLOCKED`, `REBALANCE_ACTIVE`, `REBALANCE_DURATION` |
| No real-time or async Sink runtime exists in this repository | `SINK_EVENTS`, `SINK_BACKPRESSURE`, `SINK_RETRIES`, `SINK_INFLIGHT`, `SINK_DELIVERY_DURATION` |

Other agent lanes and bounded admission credits have no full depth/rejection
series yet. The Sink dashboard explains unavailable data. A reserved catalog
identity is not proof that its subsystem is instrumented; registration must
follow a reviewed owner and completion boundary.

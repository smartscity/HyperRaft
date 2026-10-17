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
State Stripe mailboxes publish point-in-time depth, capacity, observed high
watermark, and cumulative rejection deltas through the single node sampler.
Their high watermark is the largest **sampled** depth; short spikes may be
missed. Replica inbox, ReadIndex ingress/batch, peer-send, write/query process,
administration, Server RPC outbound, and Aeron peer outbound families record
admission and release at their owners. Their high watermark is the lifetime
peak of accepted work, including an in-flight Aeron peer offer. ReadIndex
batch depth counts pending reads, not ArrayDeque batch objects. `CLIENT_INFLIGHT`
counts accepted write receipts and query processes while their bounded
completion credits remain held. A missing sample is not a zero value.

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
replication sends, receipts, and correlated log conflicts; bounded Replica and
Server queues; ReadIndex requests, quorum batches, and apply barrier wait;
client RPC outcomes and accepted completion credits; segmented log inventory,
append/truncation, physical I/O, corruption, and scheduling pressure; business
apply batches and queries; membership and leadership transfer outcomes;
Snapshot capture and follower install; recovery/replay; Group gauges;
allowlisted Aeron driver system counters; peer Transport sends, decoded inbound
messages, pressure, disconnect attempts, and administration outcomes; Replica
Agent cycle/failure signals; and Micrometer JVM binders.

The following catalog identities remain reserved without a production
registration under the approved phase exceptions. They are absent data:

| Owner state | Reserved identities |
| --- | --- |
| Rebalance runs in the independent Control Plane process; it has no Server-local exporter | `REBALANCE_OPERATIONS`, `REBALANCE_BLOCKED`, `REBALANCE_ACTIVE`, `REBALANCE_DURATION` |
| No real-time or async Sink runtime exists in this repository | `SINK_EVENTS`, `SINK_BACKPRESSURE`, `SINK_RETRIES`, `SINK_INFLIGHT`, `SINK_DELIVERY_DURATION` |

Independent Client process queues and Control Plane admission remain outside
the Server-local exporter in this phase. The Sink dashboard explains
unavailable data. A reserved catalog identity is not proof that its subsystem
is instrumented; registration follows an owner and completion boundary.

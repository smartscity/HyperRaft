# Export, Aeron, JVM, diagnostics, and health

The optional Server-local listener uses one bounded request worker and a
bounded HTTP backlog. Prometheus scrape reads only Micrometer registry
meters and published atomics. It neither locks a Replica nor reads storage
files or the Aeron driver. Standard Micrometer classloader, memory, GC, thread,
and processor binders are enabled by default with `ObservationSettings.enabled` and
can be disabled independently in the full setting.

Replica Agent duty cycles publish a node aggregate maximum, a count above
50 ms, and caught failures. The 50 ms threshold is an initial operational
default that deployments should tune from workload evidence; there is no
per-cycle histogram and no Group label on these signals. Other agent lanes
do not yet publish their own cycle measurements.

The same observation worker samples four shared `ManagedExecutor` queues and
the aggregate State Stripe mailbox reservations once per second. The sampler
publishes a sampled high watermark and the delta of owner-side rejection
counters. This does not change executor ownership. Replica, Server RPC,
write/query, administration, and transport admissions publish their own queue
depth, capacity, lifetime peak, and rejection signals at the owner boundary.

The Aeron adapter lives in `hyperraft-transport-aeron`. It inspects only
driver **system-counter type IDs and numeric keys** from `CountersReader`.
The allowlist maps stable system counters to typed HyperRaft identities; a
missing counter stays absent. A single Server-owned managed worker samples
the reader once per second after transport startup. Cumulative counter
decreases are treated as driver resets, while max-cycle native nanoseconds
are converted to seconds. A shared driver is driver-scoped and may be
visible to multiple local clients; deployments should isolate driver scope
when node-level Aeron attribution matters. Peer, image, stream, and session
positions remain outside Prometheus.

The peer Transport reports encoded bytes only after a successful Aeron
publication offer and reports inbound bytes after successful decode and a
terminal admission decision; frames returned for backpressure are retried and
not counted as admitted messages. Vote, replication, and Snapshot messages
use three fixed label values; malformed frames use the fixed `UNKNOWN`
decode-failure value.
Outbound credit exhaustion, inbound admission pressure, Aeron offer pressure,
and disconnected publications are counted at their owning Transport boundary.
These HyperRaft protocol counters are separate from Aeron driver counters,
which include native traffic beyond successful peer message offers.

`/diagnostics` collects at most 1024 immutable Group views that have already
been published by Runtime. Contributor failure makes node health `UNKNOWN`.
`/health` is derived by `HealthPolicy`: running Groups with a known leader are
`HEALTHY`, an election gap is `DEGRADED`, a stopped or failed Group is
`UNHEALTHY`, and missing evidence is `UNKNOWN`. Health never mutates Raft
state or authorizes membership changes. `HyperRaftServer.diagnostics()`
works without the HTTP listener. Restrict endpoint access at the deployment
boundary; no authentication is built into this small listener.

The fixed [reference analysis](01-JRaft-Aeron-Reference-Analysis.md) explains
why HyperRaft uses typed prebound handles and an allowlisted native Aeron
adapter instead of dynamic JRaft-style string registry lookup or exporting
every Aeron position.

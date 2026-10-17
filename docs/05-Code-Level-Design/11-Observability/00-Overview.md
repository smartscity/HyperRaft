# Observability object model and ownership

This is the architecture and ownership review for the active Observability phase. The [module boundary](../../04-Module-Architecture/11-Observability.md) owns dependency direction. The [reference analysis](../../observability/01-JRaft-Aeron-Reference-Analysis.md) records evidence from the required fixed JRaft and Aeron revisions. The Metric Catalog owns definitive names, units, tags, and budgets; operational documents cite that catalog.

## Object model

```text
ServerObservability (one per Server, lifecycle owner)
  ├── MetricCatalog (immutable typed descriptors and dimensions)
  ├── PrometheusObservationRegistry (prebound node handles; bounded Group gauges)
  │     ├── Raft/ReadIndex/Replication/State/Client/Snapshot facades
  │     ├── MembershipObservation / TransportObservation / StorageIoObservation
  │     ├── StorageSegmentObservation (per-opened-log slots; node totals)
  │     ├── ClientRpcObservation (cohesive RPC assembly boundary)
  │     ├── NodeQueue/ExecutorQueue/AgentObservation (fixed identities)
  │     ├── ReplicaQueueObservation (one Replica's bounded queue slots)
  │     └── GroupObservation (created/destroyed with Replica)
  ├── DiagnosticRegistry + contributors → immutable NodeDiagnosticSnapshot
  ├── HealthPolicy → derived Node/Group health views
  ├── AeronCounterSource (adapter supplied by Transport-Aeron)
  ├── JVM binder (one per process-local registry)
  └── PrometheusHttpServer (server-local scrape lifecycle)
```

Observation handles report events and published values. They never decide Raft transitions, retry, durability, or admission. Disabling metrics binds a Null Object with the same methods and no registry registration. A disabled exporter does not remove on-demand diagnostics.

## Responsibility map

| Concern | Owner and collaboration |
| --- | --- |
| Metric identity, type, unit, allowed dimensions, bucket policy | Immutable catalog in `hyperraft-observability`; one source of truth. |
| Registration and cardinality | `ServerObservability` binds fixed node handles at assembly. `GroupObservation` is admitted against a hard Group-series budget and closed with the Replica lifecycle. |
| Recording | Each subsystem uses its prebound typed facade at the event's natural completion point. The owner publishes gauges from cheap atomic or immutable views. |
| Diagnostics | Subsystems contribute immutable snapshots on demand. The Server composes them without exposing live maps or holding owner locks across network I/O. Peer/session detail belongs here. |
| Health | A side-effect-free `HealthPolicy` derives a view from published signals, including UNKNOWN when evidence is unavailable. It never mutates Raft state. |
| Export | The Observability module owns Prometheus translation, JVM binders, and the HTTP scrape endpoint. Scrape reads only registry state and published observations. |
| Aeron counters | `hyperraft-transport-aeron` owns the `CountersReader` adapter and maps only allowlisted system counters to transport-neutral samples. Missing counters remain absent. |
| Lifecycle | Server assembly creates one observability composite; Server lifecycle starts/stops exporter. Replica lifecycle binds/closes Group handles. No worker or exporter per Group. |

## Event ownership

| Source | Signal owner | Recording boundary |
| --- | --- | --- |
| Election, leadership, membership | Runtime Replica election/membership owner | Completed transition or vote decision; no additional Consensus state. |
| Replication and ReadIndex | Runtime leader session and ReadIndex coordinator | Accepted send/result, quorum completion, timeout, or invalidation. |
| Apply and query | State stripe / Server query owner | Actual business callback completion, with client outcome observed at the response boundary. |
| Sink | No runtime owner exists in this repository | Catalog identities remain unregistered; no synthetic success or backlog is emitted. |
| Queues and agents | Existing queue/worker owner | Admission, rejection, drain, cycle threshold, and published depth. Executor and State mailbox high watermarks are sampled once per second; actual admission slots retain exact lifetime peaks. |
| Storage, snapshot, recovery | Storage or Runtime recovery owner | Durable completion, failure, bytes actually written/read, and monotonic elapsed time. `LogIoObserver` is the Storage-owned physical I/O port; Server adapts it to prebound metrics. |
| Transport and Aeron | HyperRaft Transport boundary / Aeron adapter | A prebound Transport observer records successful peer message offers/admission, pressure, and decode failures; the driver counter scrape remains independent. |
| Control operation / rebalance | Independent Control Plane process | Server-local exporter does not represent this process. Four reserved Rebalance identities remain absent under the approved phase exception. |
| Client | Server RPC request owner | User-visible attempt, result, elapsed time, and accepted write/query completion credits. Independent Client process metrics remain outside this Server endpoint. |

## Thread and async ownership

Recording updates a bound, in-memory thread-safe handle synchronously. It never performs disk/network I/O, waits for a worker, or creates work items. The HTTP exporter owns a bounded request worker through Tools' managed executor template, outside protocol agents. One additional Server-owned worker samples Aeron system counters and shared queue snapshots once per second; it never takes the Aeron agent duty cycle or scans per-stream positions for Prometheus. Diagnostics gather at most 1024 already published views on the HTTP or caller thread without blocking Replica or State stripes. Shutdown stops admission, closes exporter and sampler, and unregisters Group series; correctness work does not depend on this order.

`StorageSegmentObservation` owns slot membership, per-Group inventory, and node
totals under one short monitor. Each fixed `NodeQueueObservation` queue family
similarly owns its slots' admission, clearing, closure, totals, and lifetime
high watermark under one family monitor. Updating a total and publishing its
bound gauge form one serialized operation; an older publisher cannot overwrite
a newer total. Clearing removes only that slot's recorded depth, and closure
removes its capacity once. These critical sections perform only in-memory
updates; scrape reads atomic registry values without taking either monitor.

## Cardinality model

The catalog defines three tiers. Tier A is node and process aggregation over fixed enum dimensions, always on when metrics are enabled. Tier B is a small fixed set of per-Group role/index/health gauges with a configured hard active-Group limit and removal on Replica destruction. Tier C is peer, session, detailed sink cursor, and raw Aeron position state: on-demand diagnostics by default. No request, operation, payload, endpoint, exception text, arbitrary class, or dynamic membership list is a label. Reaching the Group budget suppresses further series and increments a node-level bounded drop counter without affecting Group creation.

The initial budget must specify both a per-Group instrument count and a maximum active Group count in the Metric Catalog. Tests assert linear series growth and complete unregister after repeated Group lifecycle changes. Histograms remain Tier A unless a separately reviewed policy changes them.

## Dependency direction and hot-path cost

Dependency direction follows the [module boundary](../../04-Module-Architecture/11-Observability.md) and its owning [Package Map](../../04-Module-Architecture/13-Package-Map.md). Runtime, Server, and Transport-Aeron depend on Observability. Core, Consensus, Replication, Storage, Transport, Client, and Control Plane do not directly depend on it. Storage and Transport expose their own observation ports, adapted by Server; independent Client and Control Plane exporters remain outside this phase. Observability depends on Core identities, Tools lifecycle utilities, and its own metrics libraries; it does not depend back on recording modules. Transport-Aeron maps native `CountersReader` into an Observability source interface, keeping Aeron types out of Core, Runtime, and the catalog.

At startup or Group creation, a binder performs bounded registry lookup/registration once. A hot event reads a stored handle field, increments or records a primitive value, and returns. Duration uses a monotonic clock. Enabled and disabled paths have no string concatenation, reflection, registration, disk/network I/O, or per-record async task. The Replica Agent maximum uses a short synchronized update only when a new node maximum is observed. Instrument failure is isolated by the handle boundary and cannot change a protocol result. Scrape cost is bounded by registered series and does not walk mutable Runtime owners.

## Pattern opportunities

| Problem | Candidate | Decision | Reason |
| --- | --- | --- | --- |
| Subsystems need a narrow recording API | Facade | Adopt | Hides registry details and keeps one change reason per owner. |
| Aeron and Prometheus have foreign APIs | Adapter | Adopt | Infrastructure types remain in their respective modules. |
| Optional instrumentation around transport/storage operation | Decorator | Adopt where the existing port can be wrapped without obscuring completion semantics | Measures at the boundary; protocol transitions still require explicit events. |
| Multiple read-only diagnostic providers | Composite / Observer | Adopt | Compose immutable snapshots without a central subsystem switch. |
| Derived health from bounded signals | Policy Object / Strategy | Adopt | Thresholds and UNKNOWN behavior have one owner and are testable. |
| Disabled metrics | Null Object | Adopt | No repeated enablement branch in protocol hot paths. |
| Lifecycle assembly | Factory / Assembler | Adopt | Keeps registry, exporter, and per-Group handle creation out of `HyperRaftServer`. |
| Metadata identities and cardinality tiers | Value Object | Adopt | Validated concepts replace stringly typed registration. |
| Raft role itself | State | Reuse existing election owner; no Observability state machine | Observation does not own role transitions. |
| Recording all work through an event queue | Command | Reject | Adds queueing and correctness ambiguity to an in-memory update. |
| Wrapping every method | Decorator | Reject blanket wrapping | Some semantics exist only inside their owning state machine. |

## Architecture gates before completion

Review Core/Consensus imports, new dependencies, series growth, Group unregister, scrape locking, and absence of per-Group threads. Verify instrumentation failure does not affect Raft results. Verify catalog, rules, and dashboard queries refer to the same available metrics. An integration test must exercise real Aeron and durable work; unit tests alone are insufficient.

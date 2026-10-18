# Control inventory observations and operation history

Status: implementation scope authorized on 2026-10-17. Service deployment and
Release are explicitly excluded by the user; deployment stays manual. This
work does not approve Architecture Freeze or cross-Cluster migration.

## Ownership and compatibility

`ControlReadModel` owns a bounded, disposable cache of observations over the
configured inventory. It owns one managed read worker, stops admission before
closing, and never shares cached observations with mutation reconciliation.
`ClientInventorySource` adapts existing read-only Admin Observe requests;
per-node failures are data for a read view, not permission to mutate replicas.
Existing Rebalance/Drain reconciliation remains strict and uncached.

`InventorySnapshot` and Group/Node summaries are immutable sampled views.
Counts describe the configured inventory; `completeGroupInventory` remains a
deployment attestation. Unknown, stale, conflicting or incomplete readings
cannot silently become zero or a healthy result. Group rows expose effective membership roles with `membershipCommitted` and
`membershipKind`; aggregate role totals require stable committed observations.
Each Group/Node role assignment counts once, so one Node leading two Groups
contributes two Leaders. They do not create a second membership authority. Read health describes
observed availability and is never proof that a linearizable write will succeed.

New `/inventory` read routes add summary, Group and Node pages without changing
the existing `/nodes` and `/groups` ID-list response shape. Queries validate
filter/sort fields, sort before pagination, place unknown values last, and use
stable ID tie-breaking. Responses expose observation coverage and age.
Authorization is enforced before scheduling or returning observations.

Node telemetry uses deployment-configured exporter origins only. An HTTP
adapter reads the existing Server diagnostics and Prometheus surfaces with
timeouts, response bounds, no redirects and identity verification. Browser
requests cannot supply an upstream URL. Missing exporters remain unavailable;
this introduces no independent Client/Control exporter. Storage views expose
only actual exported storage measurements, not inferred on-disk contents.

## Bounds and freshness

Inventory reads trigger one coalesced refresh when a sample is missing or at
least five seconds old. One managed worker processes configured Groups with
up to sixteen concurrent Node Observe requests per Group, under the existing
Admin timeout. Samples at least thirty seconds old (or with a future timestamp)
are stale; their historical Group values remain labeled, health becomes UNKNOWN,
and aggregate role counts become null. A failed attempt replaces the old sample
with explicit incomplete coverage. No sampling work runs on a Raft protocol
thread. The refresh lifecycle is IDLE / REFRESHING / CLOSED; close stops new
refreshes and sample publication before closing the managed executor.

The configured inventory bounds retained samples (at most 10,000 Groups).
Node aggregation is proportional to sampled replica assignments plus configured
Nodes, not a nested scan of every Node against every Group. This is a memory
and admission bound, not acceptance of 10,000-Group performance. Large inventories
may be stale while the single worker scans; no Benchmark was requested or run.
`countsComplete` describes observation completeness over configured Groups;
`completeGroupInventory` independently attests whether those Groups cover the
whole deployment. `sampledAt` is the read-snapshot time; each Group's `observedAt`
is the actual sample time. Health counts do not require stable membership,
but require complete fresh coverage. Advisory health is not a quorum certificate.

Node telemetry retains sixteen recent probes for five seconds; duplicate
in-flight requests receive REFRESHING. At most sixteen distinct probes may be
in flight, subject to the HTTP worker/queue bounds; no extra pool is created.
Each probe has a three-second connect/read budget across both upstream requests
and a two-MiB response cap. DNS resolution follows JVM/OS policy. At most 1,024
local Group diagnostics and 2,048 scalar metric samples are retained; metric
truncation is explicit and histogram buckets are omitted. NaN/Inf stay strings.
`queue` selects `hyperraft_runtime_` queue/executor families; other filters select
the corresponding `hyperraft_<prefix>_` families. Responses are paginated at
1–100 items. A failed, malformed, wrong-identity, oversized or unconfigured
exporter never turns into zero metrics or healthy status. No endpoint lets a
browser supply an exporter URL.

## Operation history

`OperationTimeline` owns a bounded sequence of immutable events attached to one
`ControlOperation`. The operation appends events inside its existing synchronized
state transitions. Rebalance phases are sampled at up to 100-ms intervals by the workflow observing
the existing executor, never reconstructed from frontend polling. Short-lived
phases can be absent; this is diagnostic history, not an exhaustive audit log. Retention keeps
the first event and recent events, reports discarded-event count, and retains
terminal events. A repeated cancellation of an unchanged state adds no event.

History is process-local diagnostic state. Existing durable admission receipts
remain unchanged: restart exposes a RECOVERED event and INDETERMINATE outcome,
with explicit incomplete-history metadata. It never invents old phase events,
claims a recovered operation succeeded, or replays an admitted mutation.

### Proposed S1 extension — IN_REVIEW, not implemented

[Replica state API](16-Replica-State-API.md) owns the new per-Replica sampling,
role, progress and pagination contract. It reuses this disposable cache and
must not turn its observations into mutation authority.
[Transfer operations](17-Leadership-Transfer-Operations.md) proposes a separate
durable transfer journal for send intent, retirement evidence and unresolved
exclusion. The bounded timeline remains diagnostic; losing or truncating it
does not delete those safety records. Current receipts and code remain unchanged.

## Pattern opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| Remote observations and exporter JSON/text | Adapter | Separate transport and parsing from summaries and pages. |
| Cache bounds, freshness and refresh lifecycle | Domain collection / explicit lifecycle | One owner, fixed inventory, one managed worker; no per-Group pool. |
| Sampled summaries, query and event contracts | Value Object | Immutable and validated; null preserves unavailable values. |
| Operation transitions and timeline | State / composition | Reuse ControlOperation transitions; timeline owns bounded retention. |
| HTTP routes and browser API mapping | Adapter / Facade | Keep routing and presentation separate from observation algorithms. |
| Generic event bus/workflow engine | Rejected | No independent subscribers or workflow language are needed. |

## Verification requirements

Cover deterministic ordering and filtering before pagination, unknown/stale and
partial views, authorization, bounds, refresh coalescing, shutdown, operation
transition order/retention/recovery, telemetry identity/size/timeout failures,
and real-Aeron summaries and operations through TLS and the MGT proxy. Verify
English/Chinese browser pages, dangerous-action confirmation and actual-state
refresh. Run the normal build and existing Gates. Benchmark remains NOT RUN.

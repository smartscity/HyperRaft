# Control/MGT completion review and acceptance

Base: `6a03949` on `main`. Scope authorized by the user: complete management
views and operations support, preserve the Apple-inspired UI, perform correctness
acceptance and commit locally. Service deployment/Release remains manual;
Benchmark and Architecture Freeze are not authorized by this work.

## Scope and changed owners

| Owner / files | Change and invariant |
| --- | --- |
| `control.observation.ControlReadModel`, `ClientInventorySource`, `ObservedGroup`, `InventorySnapshot`, `InventoryQuery` | Bounded read cache, partial response coverage, stable sorting before paging and conservative nullable totals. Observations never enter mutation reconciliation. One managed Control-wide worker owns refresh; explicit IDLE/REFRESHING/CLOSED state prevents publication after close. |
| `HttpNodeTelemetrySource`, `PrometheusSamples`, `NodeTelemetryCache`, `NodeTelemetry` | Fixed configured exporter origins, node/cluster identity checks, bounded HTTP collection and retained scalar samples. Existing HTTP workers own probes; no pool per Node or Group. Unknown/failure data cannot become zero or healthy. |
| `OperationTimeline`, `OperationEvent`, `OperationHistory`, `ControlOperation` | Timeline retention stays with the operation owner and transitions append under its monitor. First/latest retention, discarded count, recovery marker and sampled Rebalance phases are explicit. Durable receipt formats and outcome semantics are unchanged. |
| `InventoryApi`, `AdminApiHandler`, `AdminApiViews`, `ControlProcess` and launch config | Additive authorized read routes and resource assembly. Existing ID lists, strict actual-state inspection, TLS, mutation idempotency, leases and cancellation contracts remain in place. Optional telemetry defaults to no exporters; old constructor signatures remain available. |
| MGT OpenAPI, generated clients, page adapter, inventory/telemetry components and pages | Real summary cards, server filtering/sorting/paging, consistent Node summary, paginated hosted links, real timeline and node diagnostics/storage metrics. English/Chinese coverage; errors hide old samples rather than continuing to show them as available. |
| Owning Control/MGT/configuration docs and integration fixture | Contracts, limits, manual publishing decision, deferred lifecycle decisions and repeatable real-stack/browser acceptance. |

## Architecture and design-pattern review

Reviewed ownership, mutable state, lifecycle, dependency direction, construction,
protocol compatibility and error paths in the final changed sources.

- Adapter: Admin Observe and Server HTTP exporters are adapted independently
  into the management read model. `InventoryApi` contains HTTP mapping and
  authorization; it does not own consensus or mutation algorithms.
- Value Object: immutable samples, rows and typed events carry explicit
  completeness, freshness and availability. Local Node aggregation owns a
  short-lived accumulator instead of scanning every Node against every Group.
- Domain collection and composition: cache and timeline owners enforce bounds;
  `ControlOperation` gains one cohesive timeline collaborator. Runtime/Server
  classes gain no observation fields or algorithms.
- Explicit lifecycle: the read worker has IDLE/REFRESHING/CLOSED states and uses
  the shared ManagedExecutor factory. Process rollback/close owns its handle.
- Existing ControlProcess assembly is sufficient for the additional adapters;
  no new framework, module, workflow engine or event bus is justified. No
  additional per-Group thread, wire message or persistent format is introduced.
- Core, Consensus, Runtime, Server and storage production implementations are
  unchanged. Existing mutation validation and actual-state reconciliation
  remain strict. Successful tests establish the checked scenarios, not a
  general protocol proof or performance claim.

Review corrections: Node detail now shares the sampled summary contract with
its list; failed browser reads hide prior samples; runtime queue metric filtering
uses the actual exported family; missing/conflicting Leader observations and
uncommitted membership do not produce exact role totals. Historical phase gaps
and recovery are presented explicitly. The locale button now follows the
resolved display locale when an unsupported browser region falls back to English.

## Executed verification

Verified source manifest (219 source/config/test files across the changed modules):
`2992a489a04e7e224058c41be6f4e71f20936dd1f0491ed6b1aa60537477f320`.
Logs, XML rollup and the manifest are retained locally under
`/private/tmp/hyperraft-control-completion-20261017`.

- Java 21 `./gradlew clean build --offline --no-daemon --console=plain
  -PincludeBenchmark=false`: PASS, 12m 47s, 87 executed tasks. Normal-module
  XML: 105 suites / 461 tests, including 160 integration tests; zero failures,
  errors or skipped tests. Existing Benchmark XML was excluded from this
  rollup; no Benchmark task appears in the executed build.
- Control regressions cover query validation/order/paging, unknown/stale data,
  committed membership, conflicting Leaders, coalescing/close, telemetry
  identity/malformed/oversized/slow responses, cache bounds/expiry/backpressure,
  authorization and legacy shape compatibility, timeline transitions, retention
  and recovery. The launch test covers absent and configured exporter origins.
- MGT typecheck, lint, format check, eight tests and production build: PASS.
- TLS proxy fixture: PASS after the final production build completed.
- Six-node/two-Group Aeron + TLS + built MGT proxy: PASS on the final backend,
  followed by browser verification of the final frontend build. Checks include Leader transfer,
  learner removal/addition, Snapshot, drain, Rebalance, summary sorting/paging,
  telemetry, real timeline phases, node outage and recovery.
- Current Gates regenerated from the final XML: PASS 153/153;
  ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0.
  These are the existing Gate definitions; the additional Control tests above
  provide separately described coverage rather than silently expanding a Gate.
- Browser: PASS for English/Chinese views, Node ID search and DRAINING state
  filter, Group ID descending order, consistent Node/list health, hosted links,
  storage metric pagination, local diagnostic roles and operation timeline.
  In the isolated fixture, an additional browser-confirmed leadership transfer
  (`51d2487a-6f46-4f53-b36f-3f0dedefb0d6`) succeeded; actual Group inspection
  confirmed node-1 at term 3 after node-2 at term 2. The `en-SG` locale fallback
  regression is covered by the eighth frontend test and a one-click Chinese
  switch in the browser. Closing the fixture produced an explicit read error
  and hid prior healthy Group rows. Temporary services and browser tab closed.
- Benchmark: NOT RUN.

## Compatibility and remaining limits

New HTTP read endpoints and optional deployment settings are additive. Legacy
`/nodes` and `/groups` still return ID lists. Existing Java configuration
constructor signatures are retained. No Raft wire version or persistent format
changes are made; this does not add mixed-version rolling-upgrade support.

Health is sampled availability, not proof of quorum or successful linearizable
writes. Inventory completeness remains a deployment attestation. Large inventory
scans have bounded memory/admission but no 10,000-Group throughput/freshness
acceptance. Telemetry requires configured trusted exporter origins; DNS resolution
follows JVM/OS policy. Metrics cap at 2,048 scalar samples, diagnostic Groups at
1,024, and the timeline at 128 events. Histories are process-local and not a
replacement for durable audit; short-lived phases may not be sampled.

The existing one-Control-process model and durable receipt-retention limit remain.
Hosted-Group UI pagination still consumes the bounded full legacy relationship
response. JOINT previous/next sets and exhaustive replica roles are not added to
the legacy Group endpoint. Safe Group bootstrap and cross-Cluster Routing/move
remain unimplemented and have a separate
[concrete design proposal](../05-Code-Level-Design/12-Control-Plane/07-Deferred-Lifecycle-Contracts.md).
Service publishing is excluded. Architecture Freeze requires a separate explicit
user confirmation; no push, tag or release is performed here.

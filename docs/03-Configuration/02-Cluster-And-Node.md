# Cluster and Node identity

`ClusterId` and `NodeId` are validated, nonblank String identities in Core.
A `Node` is the immutable pair of `NodeId` and Core `Endpoint(host, port)`.
These values identify a process and address; a Node has no global Raft role.
A Node can lead one Group, follow another, and be a learner in a third.

`HyperRaftDiscovery.registry()` supplies an immutable mapping of Cluster IDs
to Node IDs, Node IDs to `Node` Endpoints, and Node IDs to transport provider
names. It is topology input for Server validation and Client routing.
It never stores effective Group membership or decides a Leader. Server
validates configured bootstrap Group voters against this Registry, while
locally durable Raft membership controls an existing Group's actual hosting.
The Client's `ClientRouter` selects a Node and learns Leader hints from
responses; it does not open a generic `TransportClient` connection cache in
the current implementation.

External bindings vary by deployment adapter. The current Spring Boot
properties are owned by [Starter configuration](09-Spring-Boot-Starter.md);
Control Plane deployment configuration is owned by
[Control Plane configuration](10-Control-Plane.md). No future configuration
center is required by this baseline.

## Physical topology

Cluster remains the logical membership/management boundary. Region and AZ
describe physical failure domains, associated with Nodes rather than encoded
in ClusterId. A Cluster can span AZs or Regions; this does not create one
Leader per AZ. A Group still elects one Leader per Raft instance.
See [topology vocabulary](../02-Domain-Model/06-Topology-And-Protection.md)
and [Control three-zone configuration](13-Topology-And-Protection.md). The earlier phrase
"Cluster is the placement and failure-domain boundary" below does not define
a physical failure guarantee. Labels alone do not implement multi-AZ safety.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Cluster And Node

## Goal

Define the stable deployment identity used by HyperRaft.

## Cluster

A Cluster is the placement and failure-domain boundary for Groups.

Example identifiers:

```text
PROD-ZH-HNB-01
PROD-HK-03
PROD-SG-01
```

The three Core ID value objects and their validation are defined in [Core Identity](../05-Code-Level-Design/02-Core/01-Identity.md).

`ClusterId` is a stable identity, not a mutable display name.

A Group belongs to exactly one Cluster at a time.

All Replicas of that Group must be hosted by Nodes inside that Cluster.

## Node

A Node represents one HyperRaft process/runtime host.

```text
Node
├── NodeId
└── Endpoint
```

Example:

```text
NodeId   = node-1
Endpoint = 127.0.0.1:8001
```

Node identity must be resolved before Transport starts.

The source may be:

```text
application.yml
environment variables
command line
container metadata
future configuration-center adapter
```

Core only consumes the final `Node`.

`HyperRaftDiscovery.registry()` publishes Cluster-to-Node topology, Node Endpoints, and Transport provider names as an immutable snapshot. Client startup establishes connections for those registered Endpoints through `ConnectionManager` and `TransportClient.connect(endpoint)`. Group assignment and per-Group Replica roles are dynamic Client Router state, not Node or Registry fields. A Group can change its current Cluster without changing the meaning of `Node` or embedding a connection in the Registry.

## Important Boundary

Node does not own a global Raft role.

Do not model:

```text
Node-1 = Leader
Node-2 = Follower
```

Correct model:

```text
Node-1
├── Group-1001 Replica -> LEADER
├── Group-1002 Replica -> FOLLOWER
└── Group-1003 Replica -> LEARNER
```

</details>

## Replication request retention experiments

Replication windows are Runtime settings, not a storage force policy.
`ServerConfig.withReplication(new ReplicationWindowSettings(requests, bytes))`
selects a per-peer bounded window before startup. Supported experimental request
counts are 1, 2, 4 and 8; byte budgets range from 48 KiB to 384 KiB. The default
remains 1 request / 48 KiB. Sending reserves room for a maximum batch and releases
retained bytes on acknowledgement or invalidation. These settings do not change
local durability, quorum or client completion semantics. No performance-optimal
window has been established. The benchmark harness alone maps
`benchmark.replication.requests` to these explicit startup settings.

## Ordered write experiment

The JVM option `-Dhyperraft.experimental.orderedWrites=true` opts into
[ordered write publication](../05-Code-Level-Design/08-Runtime/02-Replica.md#bounded-normal-write-progress).
It is **off by default**. Each Replica samples the option once at assembly.
Set it before process startup and keep it fixed for the process lifetime.
Adapters without the optional storage capability always use separate operations.
This switch does not change the peer window, force requirements, storage format
or Apply boundary. Record the option in the JVM arguments for experiments.
The [short trial](../benchmark/analysis/2026-12-13-ordered-write-pipeline/final-report.en.md)
showed a throughput regression on empty history. Keep the default for normal use.

## Shared publication experiment

Set both `-Dhyperraft.experimental.orderedWrites=true` and
`-Dhyperraft.experimental.writePipeline=true` before server assembly.
The second option alone has no effect. Adapters must implement
`PrefixCommitStorage`. The [pipeline](../engineering/Write-Pipeline-2026-12-13.md)
retains the configured logical batch, RPC and window limits. Up to two
logical batches can share a physical storage call. A full successor may
be reserved before the active append finishes. No extra batch timer is used.
With a prior data request still in flight and its quorum unresolved, the
next physical write can be deferred for up to one heartbeat interval
(maximum 64 ms). This limit also applies when the mailbox fill wait is zero.

The [journal option](06-Storage.md#experimental-write-journal) is independent.
On v1 the storage adapter still splits data forces at its existing limit.
Use a fresh v2 directory for the journal comparison. Disabling the pipeline
does not change the storage format or remove its restart requirements.

## Write scheduling experiments

All four JVM options default to false. Set them before constructing servers
and leave them fixed. The first three require the shared publication
pipeline above. The last option acts independently in the Aeron adapters.

| JVM property | Effect when enabled |
| --- | --- |
| `hyperraft.experimental.adaptiveAck` | Pace a subsequent publication only while current voters could confirm the previous tail. Adapt the wait within the existing heartbeat and 64 ms limits. |
| `hyperraft.experimental.batchPolicy` | Allow a qualified commit to share an already due successor at least 75% full by entries or bytes. Keep earlier reservation and the optional second batch full-only. |
| `hyperraft.experimental.followerCoalescing` | Allow a queued commit advance and adjacent data to share one follower persistence operation. |
| `hyperraft.experimental.efficientDispatch` | Wake the peer poller for local sends and reduce polling on quiet peer and disconnected RPC channels. |

See [scheduling and validation](../engineering/Write-Tuning-2026-12-13.md)
for the comparison scope. These options do not change the storage format,
send window, quorum or business success boundary.

## Lookahead and worker wakeups

These optional JVM settings are sampled at construction and default to
false. Set them before starting the server. The first two depend on the
shared publication pipeline and the prefix storage capability. Worker
scheduling is independent of the log format.

| JVM property | Effect when enabled |
| --- | --- |
| `hyperraft.experimental.pacedOffers` | With the shared pipeline, adaptive ACK pacing and single reservation, an immutable successor can use existing peer credit during a prior ACK wait or a tail commit. Its predecessor must already be durable. Defaults to off. Multiple reservation mode takes precedence. |
| `hyperraft.experimental.multiReserve` | Let the dispatcher hold a second full batch. During a stable tail commit only, send eligible reserved data before that commit finishes. |
| `hyperraft.experimental.commitSharing` | Let an already due successor carry a qualified prefix regardless of fill. Recheck available work on standalone write-commit completion. This supersedes `batchPolicy` for that handoff. |
| `hyperraft.experimental.replicaIdle` | Request up to 1 ms of idle time when all hosted replicas await follower I/O on this dispatcher. Storage and roster changes can wake it earlier. |
| `hyperraft.experimental.applyWakeup` | Signal the shared State stripe on publication and close. A single retained notification per stripe covers concurrent arrivals. |

These options keep [bounded lookahead](../05-Code-Level-Design/08-Runtime/02-Replica.md#shared-publication-pipeline),
the configured admission deadline, original RPC windows, quorum checks
and successful Apply requirements. See the [implementation record](../engineering/Write-Lookahead-2026-12-13.md).

## Committed reads and paired replication

These startup experiments are independent and default to false. A setting
requests a policy. Its fast path also requires the conditions below.

| JVM property | Eligibility and effect |
| --- | --- |
| `hyperraft.experimental.applyBatchRead` | A State drain with at least two committed entries and sufficient remaining budget can request a complete hot range of up to 32 entries. A cache miss or unsupported store uses individual reads. |
| `hyperraft.experimental.peerFanout` | When an append plan targets several peers, reuse encoding only for equal replication requests in that send loop. The request identifiers remain distinct. |
| `hyperraft.experimental.pairedAcks` | A pipeline-capable storage owner collecting a successful two-batch Leader append can inspect two more queued successes subject to control priority. Requires `orderedWrites` and `writePipeline`. |
| `hyperraft.experimental.compactEncoding` | Copy each immutable entry payload into the final replication body once. Works with direct sends and `peerFanout`. |
| `hyperraft.experimental.leanPolling` | Reuse replica-local dispatcher callbacks and serialize bounded peer, membership and transfer lanes with the existing inbox monitor. |
| `hyperraft.experimental.coordinatedWrites` | Opt in to coordinated inbox, Apply and shared-driver scheduling. With ordered write pipelining, permit one bounded turn while an earlier committed Apply is running. A quiet leader can arm ingress and its own in-flight WAL completion within the existing one-millisecond watchdog. The commit decision can be deferred by up to 2 ms before a live quorum recheck. The dispatcher can share one node writer with bounded fallback and authorize one compatible follower head at worker entry. No change to configured append wait or success criteria. Off by default. |
| `hyperraft.experimental.creditWindow` | Allow bounded collection of the second flight of an already durable pair. Requires coordinated ordered pipelining and adaptive ACK assessment. Preserves the configured data window, voting, durable prefix and Apply requirements. Disabled by default. See [commit eligibility](../05-Code-Level-Design/08-Runtime/02-Replica.md#commit-eligibility-across-two-replication-requests). |
| `hyperraft.experimental.pairedDispatch` | Optional paired dispatch for a durable hot suffix with two full replication slots. Requires coordinated ordered writes and adaptive ACK assessment. May yield a single vacant slot for up to one eighth of a heartbeat, capped at 8 ms from the outstanding send. Disabled by default. See [peer refill](../05-Code-Level-Design/08-Runtime/02-Replica.md#paired-dispatch-of-durable-data). |
| `hyperraft.experimental.windowPublication` | Off by default. Under coordinated writes, accept one additional complete follower DATA request. A four-slot leader with ready pairs and no commit sharing can reserve and publish three independent ranges. See [window-aware publication](../05-Code-Level-Design/08-Runtime/02-Replica.md#window-aware-wal-publication). |
| `hyperraft.experimental.commitCarry` | On the write pipeline, an idle Leader with a qualified durable tail can process one already queued matching data reply before retrying normal commit sharing. No extra wait. Requires `orderedWrites` and `writePipeline`. |

See [State and storage](../05-Code-Level-Design/08-Runtime/03-State-Storage.md)
and [replication](../05-Code-Level-Design/08-Runtime/02-Replica.md#shared-publication-pipeline).
No change to default storage, batch limits, voting rules or completion.

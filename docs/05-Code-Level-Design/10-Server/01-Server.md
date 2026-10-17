# HyperRaftServer

`io.hyperraft.server.HyperRaftServer` is the public facade over Server-owned
assembly, hosting, client RPC, Snapshot, and lifecycle collaborators. It does
not own election term, replication progress, file format, or business apply
state. `ServerAssembler` builds the object graph; `ServerLifecycle` starts and
closes shared resources; `ServerReplicaLifecycle` owns dynamic Group hosting
and withdrawal.

## Current assembly API

`create(ServerConfig)` assembles Raft-only Groups.
`create(ServerConfig, Map<GroupId, CommittedEntryApplier>, int stateStripes)`
uses supplied appliers. `createTyped` accepts either a map of
`GroupId -> StateMachine` or the Core `StateMachineFactory`, plus the selected
`CommandCodec`, `QueryCodec`, `TypedWriteSettings`, and `ReadSettings` in its
full overload. The map and StateMachineFactory two-argument typed overloads
resolve the configured codecs and use default write/read settings. In the full
overloads, null codec parameters request configuration-based selection; explicit
overrides retain compatibility with RECORD and conflict with SBE.

`ServerConfig` currently contains `ClusterId`, local `Node`, a nonempty
`Map<GroupId, Membership>` of bootstrap Groups, `HyperRaftDiscovery`,
`ElectionConfig`, `TransportConfig`, `StorageConfig`, and
`ObservationSettings`, and `CodecFormat`. Existing constructors default to RECORD;
`withCodec(CodecFormat)` returns a validated copy. It also has single-Group convenience constructors and
accessors. The bootstrap map is part of the current public configuration
contract. Effective Group membership is recovered from durable state when
present; Registry supplies topology, never Raft membership truth.

`ApplicationCodecs` resolves selection before hosting/storage assembly. SBE in
untyped creation is rejected. The [Codec configuration contract](../../03-Configuration/12-Application-Codec.md)
owns discovery, fail-fast rules and the existing-log migration boundary.

## Ownership and lifecycle

Server validates the local Node and configured membership against Registry
facts before assembly. For each locally hosted typed Group it creates or
accepts one distinct StateMachine, opens storage, and completes committed
replay before protocol service. `ApplyCoordinator` owns ordered apply on
shared State stripes. `WriteCompletionTracker` replies with the eligible encoded business result
after commit and Leader apply; `QueryCompletionTracker` retains bounded per-Group query work
until callback completion. The Server exposes existing diagnostics and metrics
through `ServerObservability`; observation never controls protocol state.

`start`, `stop`, and `close` delegate to the lifecycle owner. Replica hosting,
Snapshot operations, membership changes, and leadership transfer delegate to
their corresponding collaborators. Only verified local removal may withdraw a
Replica. Startup failure closes already assembled resources, and shutdown
must finish or reject accepted bounded work according to its owner.

`ServerReplicaFactory` reserves the Group's bounded State registration before
binding storage and Replica observations. State apply reads the same underlying
log whose mutations the Server storage decorator observes. A preparation or
recovery failure after registration closes Replica handles, unregisters storage
inventory and diagnostics, and detaches the State Group. A rejected registration
cannot withdraw an existing Group's resources. Rollback retains durable log,
Snapshot, election metadata, and hosting intent so recovery or retry remains
possible; it does not reclaim the State stripe's lifetime mailbox reservation.

The current implementation uses Transport SPI for peer traffic and an Aeron
adapter for Client RPC. Wire framing belongs to Transport codecs. Durable
log, metadata, Snapshot, and hosting formats belong to Storage. The current FileLogStorage is segmented, with physical record and metadata
formats owned by Storage. A later ServerConfig without bootstrap Groups is
a separate design proposal, not the existing public contract.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# HyperRaftServer

The active Typed Write and Query MVP uses `createTyped(ServerConfig, Map<GroupId, StateMachine>, CommandCodec, QueryCodec, TypedWriteSettings, ReadSettings)` (with default-codec overloads). It keeps `create(ServerConfig)` for Raft-only Groups. Typed Groups reject startup with `RECOVERY_REQUIRED` when a committed log exists without StateMachine recovery. Aeron Client RPC is separate from peer Raft traffic, and `WriteCompletionTracker` responds only after Leader apply. The API and recovery sketch below is the later full design.

`QueryCompletionTracker` owns the bounded per-Group Query process list. It caps each request's relative timeout by `ReadSettings.pendingTimeout`, reports a timeout, requests cooperative interruption of a running `StateMachine.query`, and discards any late result. A callback still running after timeout remains visible as `INTERRUPT_REQUESTED` and occupies a process slot until it exits. Queries exceeding `ReadSettings.slowQueryThreshold` emit a slow Query log with Group ID, request ID, Query type, and elapsed time. A callback that ignores interruption cannot be forcibly terminated safely on the shared State stripe.

Shutdown fails admitted pending Queries with `SERVER_STOPPED` and lets the Aeron Client RPC poller drain bounded outbound responses for at most its configured send timeout before closing publications. The Client still enforces its own deadline if a response cannot be delivered.

```java
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.rpc.codec.PayloadCodec;
import java.util.Collection;

public final class HyperRaftServer implements AutoCloseable {

    public static HyperRaftServer create(
            ServerConfig config,
            StateMachineFactory stateMachineFactory,
            Collection<PayloadCodec<?>> applicationPayloadCodecs);

    public void start();
    public void stop();

    @Override
    public void close();
}

public record ServerConfig(
        ClusterId clusterId,
        Node node,
        HyperRaftDiscovery discovery,
        TransportConfig transport,
        StorageConfig storage,
        ObservabilityConfig observability
) {}

// io.hyperraft.server.application
public interface StateMachineFactory {
    StateMachine<?> create(GroupId groupId);
}

```

Server communication uses:

```text
Request<T>
Response<T>
```

`HyperRaftServer` does not define another protocol envelope.

Server creation receives codecs for the application's concrete Command/Query/query-result payloads. Assembly combines them with framework Raft payload codecs into one `ProtocolCodec`, which already includes Core codecs; duplicate type IDs or Java types fail before opening service. An unregistered business type fails its affected RPC rather than being serialized reflectively. After local Replicas recover, Server assembles one `io.hyperraft.transport.rpc.RpcServer` from its selected `TransportServer`, that codec, and the Runtime request `RequestHandler`. `RpcServer.start()` starts transport acceptance only when hosted Replicas are ready. It decodes inbound `byte[]` messages into the shared `Request<T>` model and encodes `Response<T>` after handling. Transport itself never parses protocol fields. Server shutdown closes the RPC server and then its owned Transport resources; it does not leave pending accepts or receives live.

For a Group request, Server validates `MessageHeader.clusterId` against its own Cluster and checks the local Replica's role before serving a Leader-only operation. A stale Group assignment or Leader selection is rejected; the Client refreshes its internal `ClientRouter` state before retrying. An Endpoint alone never proves leadership.

One Server receives one shareable `StateMachineFactory` directly. `ServerConfig` contains neither desired Placement nor a Node-local `List<GroupId>`. Server scans local Raft storage and recovers effective `Membership` for existing Groups; only a local Node present in that Membership hosts a Replica. Registry topology cannot reconstruct current Group assignment. Explicitly authorized first creation uses the Control Plane's validated deterministic desired placement to persist one initial STABLE Membership. For each local Replica in effective Membership, Server calls `stateMachineFactory.create(groupId)` exactly once and hands that distinct `StateMachine` to Runtime for recovery and lifecycle. No StateMachine, Replica, or Group storage directory is created for an unhosted Group. A null or identity-reused instance fails startup before service opens; each instance owns private `ApplicationState`/MemoryDB. Runtime does not import the Server-owned factory type.

`ServerConfig.discovery` imports `io.hyperraft.discovery.HyperRaftDiscovery`; `ServerConfig.storage` is the fixed `io.hyperraft.storage.config.StorageConfig` record. Server uses the local Core `Node` for its identity and listening Endpoint. Runtime resolves effective replication peer `NodeId` values through `discovery.registry().nodes()` to Core Endpoints. Server does not depend on Client.

`HyperRaftServer.create(ServerConfig, StateMachineFactory, Collection<PayloadCodec<?>>)` validates its config and application codec registrations. `ServiceLoader` discovers providers; Server selects the unique provider whose `name()` matches `config.transport().provider()`. At this dynamic assembly boundary, Server calls `createServer(config.node().endpoint(), concreteConfig)` using the selected provider's config type; an incompatible provider/config pairing fails startup. One process activates one Transport provider at a time. A caller can supply `AeronTransportConfig.defaults()` to select the default `"aeron"` provider without making Server depend directly on the Aeron implementation.

Server assembles HyperRaft's current atomic-image `FileLogStorage`, election
metadata storage, and Group-local `FileSnapshotStorage` from `config.storage()`
before recovering local Replicas. This fixed storage has no provider selection.

```text
HyperRaftServer.create(ServerConfig, StateMachineFactory, applicationPayloadCodecs)
  → local Node(NodeId, core.endpoint.Endpoint)
  → io.hyperraft.discovery.HyperRaftDiscovery.registry()
  → storage.config.StorageConfig → atomic-image FileLogStorage / election metadata / FileSnapshotStorage
  → ServiceLoader: TransportConfig.provider() matches selected provider name()
  → selected TransportProvider<C>.createServer(node.endpoint(), C)
  → TransportServer
  → ProtocolCodec(Raft codecs + applicationPayloadCodecs; Core codecs built in)
  → recover effective local Membership; separately authorized first creation persists initial Membership
  → for each hosted local Group/Replica: StateMachineFactory.create(groupId)
  → hand distinct StateMachine and private ApplicationState/MemoryDB to Runtime
  → RpcServer(TransportServer, ProtocolCodec, RequestHandler).start() after Replica readiness
  → Runtime replication: Registry.nodes().get(peer NodeId) → peer Node.endpoint()
```

The current MVP client RPC subsystem is grouped under `io.hyperraft.server.rpc`.
`ClientServiceFactory` assembles it and returns the lifecycle/view contract
`ClientService`. Namespace routing, response delivery, and the typed implementation
are package-private; write and query trackers retain their owning packages.

For the current Snapshot phase, `HyperRaftServer.captureSnapshot(groupId)` is a
manual production trigger returning a future for the durable descriptor. Server
assembly provides each hosted Group with local file Snapshot storage and passes
the optional `SnapshotStateMachine` capability to recovery and install flows.
`ServerResources` owns one shared bounded Snapshot executor per Server; no
Group or follower creates its own pool. Shutdown drains accepted local captures
before closing State stripes and shared resources.

`ClientRequestPolicy` owns immutable Cluster/hosted/typed Group admission decisions.
`ClientRequestRouter` dispatches admitted work and routes protocol failures through
`ClientResponses`; the completion trackers retain ownership of execution outcomes.

</details>

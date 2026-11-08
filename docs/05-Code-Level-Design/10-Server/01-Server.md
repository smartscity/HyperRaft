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
`Map<GroupId, GroupMembership>` of Stable bootstrap Groups, `HyperRaftDiscovery`,
`ElectionConfig`, `TransportConfig`, `StorageConfig`, and
`ObservationSettings`, `CodecFormat`, and optional `GovernanceSettings`. Existing constructors default to RECORD;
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


## Normal-write result delivery

`WriteCompletionTracker` owns `GroupWrites` admission and one `WriteResultDispatch`
worker for the typed Server. The managed worker sleeps on a coalesced signal until
notified or the earliest request deadline. `PendingWrites` owns deadline ordering,
credits and exactly-once removal. `WriteNotice` permits at most one queued reference
per admitted receipt and removes it before returning the credit. No Group owns a
thread. The separate result lane keeps user continuations and transport response
submission off State/protocol workers; a blocking continuation can delay other
results on this Server, so it does not constitute result-latency isolation.

`writeLocally(group, requestId, payload, expectedTerm, timeout)` is an additive
embedding facade over the same namespace policy, admission, result encoding and
terminal decision as RPC. It returns `CompletableFuture<WriteResponse>` without
client network transport. Cancellation of this observation cannot cancel replicated
Apply. Original-term mismatch is rejected before append; local durability alone
never reports success. Both paths preserve deadline and unknown-outcome semantics.

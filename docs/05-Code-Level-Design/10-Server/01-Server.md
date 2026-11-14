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

`PeerService` selects an execution Strategy. An endpoint whose Transport implements
`DrivenPeerTransport` uses one `ProtocolShard` task shared by every Group:
bounded input polling, ready/due Replica turns, then bounded publication attempts.
It uses the existing four-worker protocol/I/O executor; it creates no new pool or
per-Group thread. Disk, State and client-result workers remain separate. Providers
without that additive capability retain independent Transport and Dispatcher
execution. An unexpectedly exited independent Dispatcher closes peer admission
and initiates Replica retirement; its exit proof does not expose the original
worker cause, so this strategy reports an unexpected-exit failure explicitly.

`ProtocolShard` owns execution entry, stop and actual-exit proof. A queued task
that loses the entry gate cannot later call a duty. `PeerTransportRelease` owns
one native close attempt only after execution exit; a failed close is not release
proof. Both proofs are separate from `HostedReplicas` storage retirement. No
resource, log handle or hosting lease is released until all required proofs hold.

`ServerLifetime` owns single-use startup and close transitions; `ServerLifecycle`
composes resource actions outside lifecycle monitors. Public start/stop/close do
not hold the facade monitor across joins. Existing serial dynamic-hosting calls
enter a lifetime operation before doing work; stop closes new admission and
waits for those entered operations before releasing their resources. A close
requested inside startup is finalized after initialization. A close on the peer
owner or inside an entered hosting callback requests stop and submits at most
one finalizer to the existing bounded administration executor. It cannot
synchronously await itself. An external close awaits the same completion; an
administration finalizer that loses the close claim returns without waiting for
an external closer that may itself be draining that executor. Failed finalizer
submission is reported and retains resources for an external close. Reentrant
callbacks from the active close claimant do not join their own result.

`ServerReplicaFactory` reserves the Group's bounded State registration before
binding storage and Replica observations. State apply reads the same underlying
log whose mutations the Server storage decorator observes. A preparation or
recovery failure after registration closes Replica handles, unregisters storage
inventory and diagnostics, and detaches the State Group. A rejected registration
cannot withdraw an existing Group's resources. Rollback retains durable log,
Snapshot, election metadata, and hosting intent so recovery or retry remains
possible; it does not reclaim the State stripe's lifetime mailbox reservation.

`HostedLogs` owns the bounded set of opened log handles, including initial and
dynamically hosted Groups. `ServerAssemblyScope` closes successfully constructed
resources in reverse order if assembly fails before ownership transfer. Dynamic
withdrawal drains accepted Replica I/O, waits for Snapshot work, and crosses the
Group's State retirement barrier before releasing its log. Whole-Server shutdown
keeps shared I/O resources alive until Replica drain stages terminate, then closes
the logs before releasing the hosting catalog lease. A cancelled drain or a
synchronous failure before a drain stage exists does not authorize resource or
lease release. An exceptionally completed drain reports its cleanup failure
separately from the fact that accepted I/O has exited.

HostedLogs also owns one fixed LogWriteBuffers pool (four 64 KiB heap slots),
prepared at assembly. Both initial createLogs and dynamic ServerReplicaFactory
pass this same pool through immutable FileLogStorageOptions; a Group borrows it
and never closes it. After the existing drain boundary, HostedLogs closes the
pool before retiring handles, so an outstanding waiter/lease rejects an early
close without first closing a Group. It adds no executor or per-Group buffer.
The pool's acquisition/lease and physical-write rules belong to the
[Storage design](../05-Storage/07-Segmented-Log-Format.md).

The current implementation uses Transport SPI for peer traffic and an Aeron
adapter for Client RPC. Wire framing belongs to Transport codecs. Durable
log, metadata, Snapshot, and hosting formats belong to Storage. The current FileLogStorage is segmented, with physical record and metadata
formats owned by Storage. A later ServerConfig without bootstrap Groups is
a separate design proposal, not the existing public contract.


## Normal-write result delivery

`WriteCompletionTracker` routes Group writes to a fixed number of
`WriteResultStripe` owners, using `TypedWriteSettings.stateStripes()` and the
existing hosted-Group bound. One shared managed pool executes the stripes;
no Group owns a thread. A stripe serializes its own admission and receipt
retirement, while callbacks run outside its monitor and outside State/protocol
workers. A blocking callback can still delay other Groups on the same stripe.

`ReadyWriteGroups` coalesces notifications into a bounded ready-Group collection.
`WriteDeadlines` owns indexed deadline heaps for receipts and Group scheduling;
normal completion does not scan every Group or linearly search for a receipt.
Each dispatcher sleeps until notification or its earliest deadline and consumes
bounded Group/receipt batches. `PendingWrites` retains credits and exactly-once
terminal removal; `WriteNotice` retains at most one queued reference per receipt.
Receipt subscriptions are installed before reading the current Replica and Apply
views. Admission alone does not enqueue a ready receipt. Successful append signals
only if application publication has already occurred; append failure, application
publication and detected initial invalidation still signal. The separate admission
wake preserves the earliest deadline. A repeated application publication can signal
again after a previous notice was consumed; the notice mailbox coalesces queued
duplicates, while deadline membership owns exactly-once terminal removal.

Normal draining examines at most 64 receipts per selected Group and selects at
most 16 Groups per turn. Nonterminal notices count against that examination
budget. `PendingWrites` stops after the first successful terminal removal,
including on the expired-deadline path; it preserves the common remaining-ready
wake before returning. The stripe then releases its monitor and delivers that
one result before retiring another receipt. Its next iteration rechecks the
registered Group identity, so callbacks may reenter admission, unregister a
drained Group or stop the tracker. Credits return before the callback. A callback
exception does not prevent following deliveries; a blocking callback still blocks
its result lane. Shutdown may collect the bounded pending set for delivery outside
the monitor. No new callback queue, pool or public completion state is introduced.

If local registration fails after the receipt has attempted append, `PendingWrites`
closes the local application/notice, withdraws its deadline and returns its credit.
It retains the original failure and any suppressed cleanup failures. A package-private
`WriteRegistrationFailure` maps to `UNKNOWN_OUTCOME`, not admission backpressure:
the command may already have been accepted. Fatal `Error` is cleaned up and
repropagated, not mapped to a business status. This never cancels append or committed
Apply. Accounting compensation is best effort if an observer call itself fails;
observer failure cannot be silently discarded or prevent other cleanup attempts.

Unhosting atomically withdraws the route and closes receipt admission before
checking pending work. Whole-Server stop closes admission on every result stripe
before terminating receipts and stopping the shared pool.

Current staged validation and measurement status are recorded in the
[five-stage implementation record](../../engineering/Write-Performance-Five-Implementation-2026-11-14.md)
and [result-notification design](../../engineering/Write-Performance-D-Implementation-Design-2026-11-14.md).

`writeLocally(group, requestId, payload, expectedTerm, timeout)` is an additive
embedding facade over the same namespace policy, admission, result encoding and
terminal decision as RPC. It returns `CompletableFuture<WriteResponse>` without
client network transport. Cancellation of this observation cannot cancel replicated
Apply. Original-term mismatch is rejected before append; local durability alone
never reports success. Both paths preserve deadline and unknown-outcome semantics.

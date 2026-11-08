# Replica Runtime

`ReplicaRuntime` is the public local-Replica facade over the existing owner objects.
Its `role()` exposes FOLLOWER/CANDIDATE/LEADER using the single `ReplicaElection`
state machine; [Leadership](../03-Consensus/02-Leadership.md) owns that contract.
Bootstrap constructors accept the canonical `GroupMembership`. `ReplicaTopology`
binds bootstrap identities to endpoints, while `MembershipLog` reconstructs actual
membership from durable Snapshot/log history before admission.

Only an effective voter may campaign or lead. Learners remain FOLLOWER internally;
Admin reports LEARNER from the membership sets. Lifecycle and synchronization phases
remain separate. The obsolete role-transition and public apply-flow sketches have
been removed; the implemented `RoleTransitionFlow` coordinates election, reads and
leader replication without owning a second election state.

For each local Group/Replica, Server assembly calls the shared `StateMachineFactory.create(groupId)` once before recovery and passes the returned `StateMachine` to Runtime. Runtime retains that instance for the Group alone and does not import the Core factory contract. Each instance manages isolated mutable application state with application-defined resource lifecycle; the factory may be reused across Groups.

Transport envelopes are handled outside these flows; Runtime operates on protocol payloads.

For outbound replication, Runtime resolves each effective participant `NodeId` through `io.hyperraft.discovery.HyperRaftDiscovery.registry().nodes()` and passes the resulting Core `Node.endpoint()` to the peer connection owner, which calls `TransportClient.connect(endpoint)` before replication traffic and retains the returned `Connection` with one associated `RpcClient`. Replication requests use that RPC client; the Connection moves only encoded bytes. Missing topology blocks that peer connection; it does not change Membership. The Replication module keeps peer progress by Core `NodeId` and does not import Client or Discovery.


## Current MVP collaboration boundaries

Before recovery and admission, `ReplicaAssembler` invokes the bounded
`ReplicaWritePreparation` for first-append carrier/work/reservation types. This is
ordinary default startup, independent of diagnostics and benchmark settings.
It initializes classes only, executes no business request and retains no state;
initialization failure aborts assembly. User application types remain owned by
the application's `StateMachineFactory` construction, never by Runtime's catalog.
See [startup preparation validation](../../engineering/Normal-Write-Startup-Preparation-2026-11-08.md).

During `ReplicaAssembler.assemble`, `ReplicaRecovery` validates the Group's
election metadata and entire persisted log, replays only committed DATA entries,
and returns a `RecoveryResult`. `ApplyCoordinator` installs its actual replayed
position before starting State stripes; `ReplicaStorage` hands the recovered
term/vote to `ReplicaElection` when the agent starts. `ReplicaRuntime.start()`
does not scan storage or apply business commands. A recovery failure aborts
assembly before peer ingress or client RPCs start.

`ReplicaRuntime` is the stable facade over `ReplicaAgent`. Dispatcher ordering,
asynchronous storage continuations, and peer flows remain in `runtime.replica`.
The election state machine lives in `runtime.replica.election`: only
`ReplicaElection` crosses that package boundary; `ElectionRound` and
`ElectionDeadline` stay package-private. Term/vote mutation still belongs to this
single state machine, and persistence/send ordering belongs to `ElectionFlow`.

A newly persisted self-vote or granted vote starts a fresh election waiting
interval at successful persistence completion, before the formal request or grant
is sent. Disk latency must not consume the entire interval before peers can see
the vote. Failed persistence does not reset this interval or produce a grant;
shutdown cannot execute a pending persistence continuation. This changes neither
the configured timeout bounds nor the persist-before-grant safety boundary.

After pending I/O completes, the dispatcher checks due Leader heartbeats before
admitting another local append, so continuous writes cannot place every heartbeat
behind another durable operation. After control ticks it processes at most one
ordinary inbox event if storage remains idle.
Follower election timeouts are checked after ordinary ingress, unless it starts
I/O: a queued leader contact or correlated vote response gets a chance to update
election state before a delayed dispatcher starts a new round. These are distinct
ordering requirements, exposed as separate heartbeat/election steps by ReplicaProtocol.

For one higher-term formal Vote, `ElectionFlow` stages the term transition,
evaluates eligibility, and persists the resulting `(term, votedFor)` together in
one atomic metadata replacement. A rejected Vote still persists the higher term
with a cleared vote before replying. This eliminates the intermediate durable
`(newTerm, null)` write for an accepted vote without changing its wire or storage
format. Persistence failure stops the replica and never sends the staged grant.

Likewise, a Follower resumes its election waiting interval after an accepted
replication's log mutation succeeds, before acknowledging it. The interval must
not already be exhausted by the I/O that paused protocol dispatch. Empty
heartbeats with no storage mutation use their acceptance-time reset. Failed
writes never reset the deadline through a success continuation or send a success
ACK. Stale-term heartbeats never refresh the timer.

## Autonomous ordered normal-write storage

The Replica protocol owner reserves logical indices and binds request receipts,
then submits immutable commands to OrderedStorageQueue. LeaderLogReservations
owns only the term-scoped logical tail; it retains no pending request queue.
The shared storage worker coalesces adjacent same-term contiguous appends within
maxEntries/maxBytes and consumes subsequent commands without waiting for owner
completion collection. ReplicaStorage remains the internal facade for submission
and owner-only callbacks. No per-Group worker or pool is created.

Retained append entries and bytes, including running and completed-but-uncollected
receipts, are bounded by AppendSettings.capacity/queuedBytes. Ingress has its own
separate bound. Partial remaining credits can admit a smaller batch; admission
need not wait for an entire maximum batch to fit. The worker yields after eight
physical commands by resubmitting to the existing shared executor. Executor
rejection and fatal I/O failure terminate outstanding work without lost receipts.

Leader APPEND and monotonic COMMIT permit memory-only durable-prefix replication
and correlated same-term ACK observation. One commit may queue behind existing
appends and before later appends; eligibility still requires local durability and
the existing current-term quorum. Its completion notification must be collected
before another commit can be admitted. Apply is notified only after durable
commit completion. Logical reservation never advances a vote or recovery boundary.

Term/vote, snapshot, destructive operations and cold reads require a fully drained
queue and remain exclusive barriers. Queued peer/control messages suppress fresh
append refill, bounding the old-epoch backlog before a transition. An accepted
exclusive resource preparation/read/cleanup still drains during shutdown so its
existing snapshot owner can close the resulting handle. Unstarted append/commit
commands are rejected on stop; active I/O is awaited; late success callbacks do
not run. No old-term queued append can cross the persisted new-term barrier.

Storage completion signals wake the existing protocol owner but execute no
protocol work. The owner collects immutable completion receipts in submission
order; disk progression does not depend on that collection between batches.
Eligible replication may overlap a submitted append with an already durable
prefix. If a queued batch's prefix is not yet durable, memory replication resumes
from the durable view after storage progress; speculative reservation is not a
new public log view. The wire/storage format and commit/Apply guarantees remain
unchanged. See [implementation and validation](../../engineering/Normal-Write-Autonomous-Storage-2026-11-07.md).

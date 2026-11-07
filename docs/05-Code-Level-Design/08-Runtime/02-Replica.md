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

## Bounded normal-write progress

The single storage slot remains the reservation barrier for ordinary appends.
Leader APPEND and monotonic Leader COMMIT operations permit memory-only durable
prefix replication and same-term successful head ACK observation while pending.
Cold reads, snapshot work, election persistence and other operations remain full
barriers. Commit completion rechecks quorum eligibility once because later ACKs
may have arrived during its I/O; it does not require retransmission to resume.
Apply notification still follows successful commit persistence.

Storage completion signals unpark the already existing owner thread. The signal
never executes protocol continuations; failure and success are consumed by the
owner as before. This avoids waiting for the next idle polling timeout while
preserving the single storage slot. Local append completion checks durable quorum
eligibility before delivering local receipt callbacks. Empty-slot ACK priority
from the earlier experiment is removed; ordinary inbox fairness remains intact.

## Bounded Leader admission ahead of storage

Ordinary append ingress still uses the Tools Disruptor adapter. The Replica owner
may reserve one additional mailbox batch per dispatcher pass during classified
Leader APPEND or COMMIT storage operations, provided no peer/control message is
queued and the pending owner has capacity. Term/vote, snapshot and destructive
operations remain full admission barriers.

PendingLeaderAppends owns the logical reservation tail, term and queued receipt
identities. At most two configured batches (2 * maxEntries and 2 * maxBytes)
wait beyond the active storage batch. No public or persistent log index is
advanced by reservation. LeaderAppendFlow submits one contiguous storage batch
only while storage is idle, coalescing pending requests within the original
maxEntries/maxBytes limits. Existing disk/replication overlap begins at that
submission, not at speculative reservation.

ReplicaStorage still owns one actual operation and owner-only continuations.
A queued control message suppresses refill of the reservation queue, so at most
the bounded reserved backlog precedes normal control ingress. Role/term changes,
conflicting durable index advancement, stop and failures reject invalid pending
receipts. No reservation can count as durable, committed or applied success.
This adds no worker or pool and does not change protocol, storage formats or
recovery boundaries. See the [implementation and verification record](../../engineering/Normal-Write-Pipelined-Admission-2026-11-07.md).

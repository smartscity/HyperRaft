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

The dispatcher checks due Leader heartbeats before admitting local appends.
`ReplicaTurnBudget` distributes a reusable turn into at most four alternating
rounds: up to eight completion receipts, eight eligible head ACKs, commit-progress
flush, one append opportunity, then replication scheduling. The initial completion
drain uses round one's allowance. Overall limits remain 32 completions, 32 ACKs,
four append opportunities and 250 microseconds; unused per-round reservations are
not carried forward. An ordinary mixed inbox drain reserves one possible append
opportunity. Successful outer completion collection or ordinary ingress belongs
to that same first round: the inner storage-progress loop consumes this prior
work once when deciding whether another round is useful. Crossing into the inner
loop does not discard progress, reset a quota, or extend the deadline. Empty later
rounds still stop immediately. Control ticks retain precedence when storage is idle. Every category
gets its first-round opportunity even after a preceding pause; later rounds must
start before the deadline. An opportunity is an attempt, not a guaranteed completed
request; eligibility, queue capacity and control barriers may prevent work. No
operation is interrupted mid-protocol transition.
The budget and callback adapters are allocated once at agent assembly, not per turn.
Head ACK eligibility and the append-ahead barrier never bypass queued peer or
control work, including higher-term responses, conflicts and votes.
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

Leader APPEND and monotonic COMMIT permit memory-only replication and correlated
same-term ACK observation. AcceptedLeaderLog owns immutable accepted entries and
their prefix identities within the existing append entry/byte bounds. It retires
only collected durable append ranges; a storage worker publishing metadata does
not independently retire this owner-held view. PendingDurableAcknowledgements
keeps the highest validated remote prefix per peer, allowing its send window to
continue while its locally durable portion alone advances consensus matches.
A typed `StorageWrite.Commit` carries an owner-qualified index and term, storage
identity and timeline. `canEvaluateCommit` first enforces RUNNING and the absence
of an exclusive barrier before quorum/durability evaluation. After qualification,
a typed admission gate rejects duplicate, decreasing or different-term retained
targets. `CommitProgress` bounds all typed commit receipts at 32 across queued,
running and completed-but-uncollected work. It derives the highest retained target;
the existing `candidate > log.commitIndex` check covers previously collected work.
Legacy opaque commit actions retain the serial-completion gate and never merge.
Typed work waits for an opaque tail receipt to be collected, even after its I/O
finishes; the production path uses typed commands throughout.
Append entry/byte credits remain independent. Full commit receipt capacity defers
advancement until collection; direct submission beyond the bound returns BACKPRESSURE.
Collecting an older ticket cannot remove a newer identity. Exclusive transitions
still require every retained ticket to be collected.

The shared worker combines only adjacent compatible typed commits in a bounded
immutable `StorageWrite.CommitBatch`. One metadata publication covers its highest
target, while every original ticket still completes once in FIFO order. A later
admission cannot change an executing batch. `StorageWrite.AppendCommit` additionally
combines compatible contiguous same-term appends within the existing entry/byte
limits. Before executing, all targets must fit the locally durable prefix captured
before that transaction; newly appended entries cannot authorize their own commit.
The worker uses `replaceSuffix(oldLast, entries, maximumTarget)` only with an
append beginning at oldLast+1, so the truncate step is a no-op. Existing data forces
precede one metadata publication covering both durable last and commit indices.
An isolated commit is flushed immediately without waiting for future append work.

Every original commit target retains BEGIN/DURABLE trace markers and owner-only
COMMITTED callbacks; a merged append has one covering physical BEGIN/DURABLE pair.
Commit and append service spans may therefore overlap. They are not additive,
and indexed term validation is in-memory execution cost, not a disk read. Storage
never certifies quorum or substitutes accepted memory for the durable/recovery
boundary. The existing commit/Apply success conditions remain authoritative.

Term/vote, snapshot, destructive operations and cold reads require a fully drained
queue and remain exclusive barriers. Queued peer/control messages suppress fresh
append refill, bounding the old-epoch backlog before a transition. An accepted
exclusive resource preparation/read/cleanup still drains during shutdown so its
existing snapshot owner can close the resulting handle. Unstarted append/commit
commands are rejected on stop; active I/O is awaited; late success callbacks do
not run. No old-term queued append can cross the persisted new-term barrier.

`ReplicaAssembler` shares one `ReplicaReadySignal` between storage and inbox.
`ReplicaStorage.beginTurn` binds the actual protocol-owner thread. Successful
append, peer and local-control admission and storage completion unpark that owner
without executing protocol work. A permit survives publication before park; stop
clears the owner reference. No new worker or per-Group thread is introduced. The
owner collects immutable completion receipts in submission order and batches diagnostic publication; disk progression remains autonomous.
LeaderProgressBatch combines repeated commit/send intentions while preserving
individual receipt callbacks and checks the newly eligible commit before fresh
append refill. During an active turn, ordinary append replication captures its
immutable send batch after the bounded admission opportunities, using the final
accepted prefix instead of occupying a peer window with the first small batch.
This does not wait for future arrivals or expand the turn, entry, byte or window
limits. Outside a turn, immediate capture remains available. At turn close,
`sealTurnIntentions` first qualifies commit and queues peer intentions while the
storage submission scope remains open. `ReplicaAgent` then closes that scope,
starting an idle consumer before `pumpReadyPeers` performs final encoding/sending.
This preserves same-turn fusion while overlapping available I/O with the final
send pass; already-running consumers remain autonomous. A final-send failure does
not roll back started I/O, and termination still drains/rejects retained work.
The final pump returns actual progress through ReplicaProtocol to ReplicaAgent: a real send
prevents an unnecessary dispatcher park, while a blocked intention alone does
not count as work. Failure or term loss cannot turn a deferred intention into a
success receipt. An idle storage consumer is scheduled at the end of the owner
submission scope, allowing same-turn appends to coalesce without a timer or sleep;
existing consumers continue. Only APPEND defers idle startup; COMMIT and exclusive
work schedule the existing serial consumer immediately, without bypassing queued
predecessors. See the [five-stage revision](../../engineering/Write-Pipeline-Five-Stages-2026-11-12.md).

Replication can use a contiguous accepted prefix before local durability. It
still uses bounded per-peer request windows, immutable RPC identities and the
existing durable/cold-read fallback. Term loss clears the accepted view and peer
claims; exclusive barriers protect snapshot/truncation identity. Accepted progress
is never substituted for durable lastIndex, election or recovery state. Commit
eligibility, durable commit publication and Apply success semantics are unchanged.
The [pipeline revision](../../engineering/Write-Pipeline-Replica-2026-11-11.md)
is implementation-only, with all validation NOT RUN at the user's request.
[Historical autonomous-consumer validation](../../engineering/Normal-Write-Autonomous-Storage-2026-11-07.md)
does not validate the new revision.

## Ready and timer scheduling (A2, 2026-11-14)

`ReplicaDispatcher` has a caller-driven duty for composition by Server and retains
its shared-executor `start` entry. `ReplicaDispatchGeneration` owns each execution
lifetime; `ReplicaSchedule` owns one deduplicated ready ticket and one indexed
heap timer per registered Replica. An idle Group runs only after a signal or an
eligible owner deadline. There is no fixed full-roster polling fallback.

Tickets transition through IDLE, QUEUED, RUNNING, RESIGNALLED and STOPPED. A signal
while RUNNING survives the turn's deadline calculation and places that ticket at
the ready tail. Ready/timer changes hold a short scheduler monitor; protocol steps,
owner deadline calculation, lifecycle methods and wake callbacks run outside it.
The consumer uses the existing `ReplicaRuntime.step` / `ReplicaAgent.step` path,
including its current turn, completion, ACK and append bounds. A hot Group cannot
replace another Group's ready position. Timer updates/removal retain one identity
and do not accumulate stale entries.

`ReplicaReadySignal` connects successful inbox/read/typed-transfer/governance
admission and storage completion to that ticket. Accepted ReadIndex completion
also signals the owner for cleanup and transfer/governance continuations. Snapshot
freeze/restore completion and Leader Snapshot publication failure publish ready
work; callbacks do not advance the protocol themselves. Governed membership
result completion and external snapshot-baseline handoff also signal readiness.
Late signals after detach cannot revive an old registration.

Deadline authority stays with the existing owners: election eligibility,
heartbeat/request retry, open ReadIndex batch sealing and every pending read
expiry, source-transfer attempts, quorum probes, prepared governance slots, and
Snapshot chunk retry. ReplicaAgent aggregates these deadlines under its own
serialization boundary. An exclusive storage barrier suppresses only actions
which cannot currently run; its completion signal restores their opportunity.
Read expiry and legal heartbeat work remain eligible. State sampling has its own
100 ms maintenance deadline; a failed sample retains publication age but schedules
its next attempt rather than spinning on an expired timestamp. Sampling does not
control Raft eligibility.

Snapshot publication failures notify the owner once per completed send. The next
attempt is eligible no earlier than that send's start plus the configured
heartbeat interval; this is bounded failure backoff, not the global heartbeat's
phase. Both retry execution and timer publication use that same eligibility.
The original chunk ACK timeout, correlation and term checks remain unchanged.
Append retry timers exclude peers requiring or already transferring a Snapshot;
their existing flights remain owned until normal ACK, installation or epoch
cleanup. An expired flight which cannot run must not keep the ready queue hot.

`open(wakeup)`, `doWork(maxTurns, deadlineNanos)`,
`nextDeadlineNanos(nowNanos)`, `onOwnerThread()` and `termination()` form the
caller-driven facade. `close()` stops claims and wakes execution without waiting
for owner work or storage. The read-only termination stage proves that this
generation's duty has exited; it does not prove transport or storage exit.
Server separately waits for its execution and Replica-retirement proofs.
If a caller-supplied wake callback throws during close, its failure propagates,
but the actual no-duty/no-task exit proof still completes in the cleanup path.

Legacy `start` retains close-before-start and restart after a prior independent
generation actually exits. Restart during termination is rejected, instead of
allowing two owners after Future cancellation. Every generation has fresh tickets
and a distinct proof. New driven mode has one ownership lifetime and cannot reopen
or switch to legacy mode, so an old caller cannot drive a replacement generation.
The approved composition, lifecycle and validation matrix are recorded in the
[A2 implementation design](../../engineering/Write-Performance-A2-Implementation-Design-2026-11-14.md).

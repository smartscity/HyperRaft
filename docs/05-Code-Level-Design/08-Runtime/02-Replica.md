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
After an empty peer check, the inbox records the existing dispatcher under
its admission lock. The next accepted peer message clears that registration
and signals the dispatcher. An early wake leaves a permit for the next park.
A wake grants no permission to reorder the queue or bypass outstanding I/O.
Stop clears the reference. Periodic polling remains available.

[Inbox polling](../../engineering/Write-CPU-2026-12-15.md) can bind
handlers once at assembly. Each poll still checks the current head and
protocol state. The inbox monitor serializes every operation on bounded
peer, change and transfer lanes, including stop and head rechecks.
The default append lane uses the existing ring. The coordinated policy
may also place the bounded append FIFO under this same monitor. Its owner
continues to enforce oldest admission time, ordered term validation, byte
limits, stop settlement and the full-batch wakeup.

The shared dispatcher merges a scheduling result for every group in
a pass. A completed follower append counts as progress. If nothing
else progressed through the full protocol turn, the coordinated owner
can arm the ordinary follower readiness checks without running another
empty turn. Any active sibling overrides this hint. Failed arming after a
completion returns immediately.
The existing election horizon, pending reads, transfer, governance,
snapshot and ingress checks still apply. A change in roster or a new
event cancels the wait. Standalone callers retain the progress boolean.
Only the owner collects the storage outcome and sends a response.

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

## Shutdown and directory handoff

`stop()` closes admission. Only successful completion of `stopAndDrain()`
authorizes the Node lifecycle owner to replace the Replica or delete its
files. Cancellation of an individual observer never settles the shared drain.
The Node waits outside the dispatcher. A callback that requests shutdown on
the dispatcher must return before waiting.

`ReplicaLifecycle` installs the terminal state and a single drain completion
before any shutdown callback. `ReplicaAgent` closes storage, inbox, transfer
and governance admission immediately. Read admission and outbound peer sends
check the same lifetime. A stop inside a dispatcher callback defers teardown
until that turn unwinds. This includes an executor handoff whose task was
accepted before its completion handle returned to the dispatcher.

`ReplicaStorage` rejects submissions from the interrupted turn. An unsent
term or vote produces no reply. A previously accepted save can still become
durable. The owner passes its actual completion to both
[snapshot owners](04-Snapshot-Sink-Recovery.md) before detaching protocol
continuations. The drain covers their outstanding I/O, installation and
cleanup. A successful drain establishes quiescence, while recovery uses the
durable files to determine which operations succeeded.

## Bounded normal-write progress

The [ordered write experiment](../../03-Configuration/02-Cluster-And-Node.md#ordered-write-experiment)
controls early reservation and shared publication. With the experiment off
the dispatcher waits for the current operation to complete before reserving
another batch and persists commits separately. Receipt lifetime checks and
bounded peer scheduling apply in either mode.

The dispatcher owns one storage mutation and at most one bounded append
batch, either staged or submitted. During a monotonic Leader APPEND or
COMMIT it can observe same-term successful responses at the head of the
peer inbox and replicate the durable prefix from memory. Cold reads, term
persistence, snapshot I/O and destructive writes remain barriers.

### One batch behind a tail commit

Only a Leader commit covering the entire durable tail on a capable adapter
allows early reservation. The inbox retains a partial batch and its original
deadline and byte credits. A full batch can transfer only when no peer or
local control item is queued. Pending leadership and governance commands,
active transfer or membership work, and deferred cold replication also
take priority. The owner checks lifetime and term again after completing
stale requests because a callback can stop the replica.

`LeaderAppendFlow` binds the immutable batch and may send it to eligible
peers against the existing durable prefix. The owner retains its byte credit
and local receipts. Early acknowledgements remain subject to local durability,
term, peer, request and window checks. Commit completion must succeed before
the reserved append reaches the worker. Dispatch resumes that exact reservation
before another operation can reuse its indices. A mismatched prefix is fatal.
A failed predecessor, rejection or shutdown terminates every reserved receipt.
Already offered entries have an uncertain outcome. The agent serializes stop
and protocol dispatch without an outer facade lock.

### Commit during an append

At an append completion, a quorum-qualified durable tail may share the
publication of an already full successor. The owner never waits for the
batch to fill. `LeaderAppendOpportunity` enforces the same control priorities
as early reservation. The inbox checks all pinned terms before transferring
the batch. A mismatch leaves it queued, so its rejection callbacks cannot run
before the earlier receipts. On synchronous rejection of a combined operation
the dispatcher fails the predecessor before returning failure to the inbox.

During an ordinary append, including a partial batch, the owner may also
qualify an older durable prefix while the batch is being forced.
Both paths use the same
current-term quorum algorithm. A per-append
`AppendCommitWindow` transfers only a monotonically increasing index to the
[storage capability](../05-Storage/01-Log.md#optional-publication-of-an-older-commit).
The storage worker cannot make Raft decisions. The dispatcher joins the
publication, signals Apply for any included progress and rechecks late ACKs
before completing local receipts. A commit-only completion also rechecks
quorum progress, so no new response is needed.

In a combined publication the commit submission and I/O markers indicate
the worker's sampling point. V1 samples after the data force. The opt-in
[journal](../05-Storage/08-Publication-Journal.md) samples before its combined
force. The markers do not measure the time of the original quorum decision
or isolate executor queue latency.

Storage signals wake the existing owner. Cold reads and snapshot sends
deferred during eligible storage work share a bounded scheduling opportunity
before fresh inbox work. Peer retries keep their original identity. No
per-Group thread or second storage worker is introduced.

### Shared publication pipeline

The [pipeline option](../../03-Configuration/02-Cluster-And-Node.md#shared-publication-experiment)
extends the ordered mode above. The active operation holds an immutable
submitted end. By default one full successor can bind indices after that
end or after a stable tail during its commit. A submitted append must be
durable before its successor can be sent. The dispatcher checks the exact
published prefix, term, leadership and Apply eligibility again before
local handoff. A queued control or higher-term message prevents further
lookahead. It may follow a reservation that already owns its range.
Failed or stopped predecessors terminate all held receipts.

`LeaderPublication` owns at most two adjacent logical batches and their
independent bindings. A second batch may join when the first reaches its
entry limit and the second is already full by the mailbox rules. The
storage worker receives a single contiguous list.
Each batch retains its own 32-entry and 48 KiB upper bounds. The worker may
therefore own up to 64 records and 96 KiB, plus one dispatcher reservation
of at most 32 records and 48 KiB under the original pipeline. Inbox, transport and peer credits remain
separately bounded. Byte credits are released by the worker on exit, or on
the dispatcher for work never submitted. Submission, I/O and durability
markers describe the physical list. Reservations and sends describe logical
batches. A successful local receipt only certifies local persistence.

The optional [peer encoding strategy](../../engineering/Peer-Fanout-2026-12-14.md)
retains up to two encoded replication bodies during a multi-peer append
send loop. Full immutable request equality includes prefix and commit
metadata. Each peer retains its own envelope, request ID, tracking and
offer result. Retries and independent catch-up do not share this scope.
The channel independently selects a [payload copy strategy](../../engineering/Replication-Encoding-2026-12-15.md)
that can size immutable entries by length and copy their payloads directly
into the private replication body. No mutable entry array escapes.

At successful collection, the dispatcher normally processes at most two
queued same-term successes before rechecking quorum. The optional
[paired collection policy](../../engineering/Paired-Acks-2026-12-14.md)
can take up to two further eligible head replies for a successfully
completed two-batch append. It yields to local control and never skips
an ineligible peer message. Every response still requires correlation
and the existing durable match and quorum checks. A qualified older prefix,
including a prefix shorter than the durable tail, may share a ready
publication after an ACK or append completion. A standalone commit remains
mandatory when no successor takes responsibility. No speculative index can
qualify a vote. See [peer correlation](../04-Replication/03-Progress-Conflict-Catchup.md).

On an idle ACK with the entire durable tail already qualified,
[commit carry](../../engineering/Commit-Carry-2026-12-15.md) can clear
one remaining peer reply ahead of queued appends. It requires a live
same-term data flight for that peer and request ID covering the exact
tail. The inbox checks head identity and local priority again after
decoding. The normal carrier policy still decides whether a successor
is due. The original candidate cannot advance as a result of this check.

With [multiReserve](../../03-Configuration/02-Cluster-And-Node.md#lookahead-and-worker-wakeups),
`LeaderReservations` can extend a full first reservation with one full
successor after rechecking priority and term. The reserved publication
accounts for at most 64 records and 96 KiB beyond the active publication.
Together the two owners can therefore hold at most 128 records and
192 KiB of log data including record envelopes, in addition to the
independently bounded inbox and peer windows.
During an in-flight commit covering the whole durable tail the first
reservation can be sent early. A later second batch can join only behind
the exact request still ending that peer's window. A retired first offer
or a full window leaves ordinary durable catch-up responsible. The local
publication remains serialized. Early ACKs cannot advance the confirmed
position beyond local durability or release business results.

With [paced offers](../../03-Configuration/02-Cluster-And-Node.md#lookahead-and-worker-wakeups)
the dispatcher retains one full immutable successor. It may send that
successor while waiting for a prior ACK or during a commit covering the
entire durable tail. The previous data must already be durable. The inbox
signals its armed dispatcher when count or byte pressure allows a full
reservation. The usual dispatch pass still checks term, ordering, capacity
and control priority. The signal cannot take work off the inbox.

A handoff carries the original offer identities across local submission.
When one adjacent batch joins at submission, only a peer whose exact
first flight still ends its window can continue that flight. The session
enforces the peer credit and deferred durable match bounds. A stale or
retired request triggers no continuation. Newly available peers still get
the ordinary append plan and lagging peers can catch up after publication.
Storage failure or shutdown settles the reservation under the existing
unknown-outcome rules. Business success requires durable commitment and
ordered Apply.

With `commitSharing`, the owner can use any already due, term-eligible
first batch to publish a qualified older prefix. The same opportunity
exists if additional ACKs qualify another prefix while a standalone
write commit is in progress. A new handoff after that commit cannot
retain earlier receipt callbacks. No additional fill timer is started.
The usual fallback is an immediate standalone commit.

After a successful append with no qualified advance, `PublicationCredit`
can defer the next physical write while an outstanding data RPC covers the
published tail. Its deadline is the earlier of one heartbeat interval and
64 ms after local collection. Receipt binding, reads, heartbeats and peer
catch-up can still progress. The dispatcher can park until a message or
its next normal tick. A control barrier, loss of eligibility, cold work,
an ineligible peer head or expiry ends pacing. A duplicate reply cannot
renew the deadline. This scheduling delay is distinct from the configured
mailbox fill wait. There is no grace period to wait for client arrivals.

The optional [prior Apply turn](../../engineering/Continuous-Write-Pipeline.md)
adds a bounded scheduling dependency between two existing operations. The
ordinary policy still immediately persists a qualified prefix. Only a
successfully collected data publication that carried a full prior committed
batch can allow a single yield to that active State operation. It requires
the current durable tail in the same term and the original committed index.
Empty demand or an unmeasured partial batch can yield only while that
independent Apply is unfinished. After Apply the coordinated whole-carrier
policy can use a [measured admission span](../../engineering/Continuous-Write-Pipeline.md#cw8791--whole-batch-publication-and-follower-handoff).
The compatible builder must have at least two admissions with distinct
times since collection. Project the entry limit from the mean interval
between the first and latest admission, rounding up to nanoseconds. Only
a future seal inside the remaining budget can retain the turn. Replace the
deadline with that earlier estimate. Slower progress cannot extend it.
No credit, callback or log position transfers on this hint.
The maximum delay is bounded at the
decision by the time of the previous publication, one eighth heartbeat
and 2 ms, whichever is shortest. The dispatcher checks the original
absolute deadline on every pass. Priority work, a complete batch, pressure,
a stale pin, loss of eligibility or expiry ends arbitration. The dispatcher
rechecks live quorum even for a standalone commit. The due strategy still
ends the yield on the first append. No new worker or timer is introduced. The 200 µs poll watchdog
and producer wakeup remain in effect. The deadline bounds the scheduling
decision, not OS scheduling latency. Restart never restores hints.

The [scheduling experiments](../../03-Configuration/02-Cluster-And-Node.md#write-scheduling-experiments)
add three independent choices within the pipeline.

* Adaptive credit considers the effective voters with a confirmed tail
  plus those with successful local offers covering that tail. The latter
  can justify pacing only. They never qualify a commit. Joint membership
  requires both majorities. The remaining wait observed between local
  publication and a qualifying ACK adjusts the next budget within the
  fixed cap. See [eligibility and adaptation](../../engineering/Adaptive-Publication-Credit-2026-12-13.md#eligibility-and-adaptation).
* The optional carrier rule applies only while publishing an already
  qualified prefix. A partial successor must have reached its original
  deadline and at least three quarters of its configured entry or byte
  limit. This threshold applies outside coordinated writes when `commitSharing` is off. All ordinary
  term, admission and control checks still apply.
  If no eligible work is ready, submit the standalone commit immediately.
* The [follower pairing rule](../../engineering/Follower-Publication-2026-12-13.md)
  accepts one commit-advancing empty RPC next to contiguous data, in either
  order. Each original request retains its own matched prefix. Both replies
  follow the shared durable operation.

Fatal worker failures are collected before the read tick. If a worker fails
concurrently, the storage adapter preserves the original cause. Terminal
diagnostics use the last published log positions so that a failed adapter
cannot hide the failure or prevent drain. Reopening determines durable state.

On an empty pass the optional [dispatcher idle policy](../../engineering/Replica-Idle-2026-12-13.md)
can extend the requested pause only when the entire captured roster
is waiting for unfinished follower replication storage on that worker.
Mixed rosters retain normal polling.

### Node write execution

The coordinated pipeline can route the log operations of a dispatcher
roster to one shared node writer. The dispatcher attaches the writer
before stepping a new roster. A single outstanding claim excludes
other operations from this lane. A busy lane routes them directly to
the original bounded executor. A rejected handoff leaves no claim
behind. The existing storage slot still serializes each replica. Election
metadata, snapshot work and non-pipeline adapters keep the old executor.
The dispatcher releases the managed writer on shutdown. No extra
consensus event, unbounded backlog or per-group worker is involved.

When the dispatcher has followed a leader and validated the durable
tail, it can authorize the follower operation to take exactly one
compatible next replication after the worker inspects the first prefix. This is a one-use transfer
of the same inbox predicate under the existing full follower barrier.
The worker never dispatches an RPC or advances election state. After
decoding outside the monitor, the inbox must still be open with the
same head and no competing priority. Stop closes that admission before
detaching work. A successful force releases only the original capped
positions to the dispatcher. An interrupted or failed publication never
produces a success. Eligibility, entry limits and independent caps follow
[the existing pairing rules](../../engineering/Follower-Publication-2026-12-13.md).

After a progress pass consisting entirely of blocked followers the
dispatcher can arm the same bounded completion wait immediately.
Collection, roster changes, other runnable groups and leader ticks
take precedence. See [CW19–24](../../engineering/Continuous-Write-Pipeline.md).

With experimental coordinated writes the publication lane coalesces
completion hints for one dispatcher pass. The dispatcher clears the hint
before scanning the roster and registers its waiter before the final
idle check. Each Group keeps its own future, bounded admission, error
handling and protocol continuation. A wake carries no protocol decision.

For an already qualified full-tail commit, the owner can attach one
eligible admitted append before submitting the command at the end of
the same turn. The original prefix alone qualifies for commitment.
Without a carrier the owner dispatches the standalone command immediately
at that boundary. The slot settles rejected work and the accepted worker
owns byte release. This experimental policy remains isolated after the
[CW31–35 review](../../engineering/Continuous-Write-Pipeline.md).

In the coordinated policy a commit can take only a whole successor
or one sealed by an existing capacity or byte boundary. Outside the
[independent Apply turn](../../engineering/Continuous-Write-Pipeline.md#cw8286--dispatch-from-publication-and-ingress-events)
the commit is issued immediately. The normal append deadline remains
active and a late full reservation can attach until worker acquisition.
The independent commit completion rechecks live quorum and admission
without capturing prior receipts. The separate legacy commitSharing
override retains its explicit due rule. This supersedes the short split
experiment. See [CW47–51](../../engineering/Continuous-Write-Pipeline.md).

After an empty coordinated pass the dispatcher may arm a follower's
empty peer, append and control queues for the same readiness hint used
by the publication lane. Each admission monitor checks for prior work
before registering the hint. Any subsequently accepted command signals
after enqueue. Pre-vote, campaign, a due election, pending reads, snapshot
installation and unrelated storage barriers veto the follower ingress wait.
The dispatcher checks readiness again after the scan, verifies the roster
identity and subtracts the scan time from the existing one millisecond
watchdog. After progress, only an entirely storage-blocked follower roster
can use the storage wait. Each WAL outcome remains owned by its group.
See [CW36–40](../../engineering/Continuous-Write-Pipeline.md).


### Coordinated leader publication readiness

After a completely idle pass the same dispatcher can arm an unfinished
leader data or commit operation. The submitting thread and event set must
match the storage command. A staged tail command still requires submission.
The owner rechecks heartbeat horizon, peer send queue, snapshot installation,
prior Apply, read credits and priority lanes. A pending read, command or
full reservation prevents this longer park. Read admission and ingress
publish their next wake under their own admission locks. Peers and controls
always signal. Partial appends trigger a reservation wake only at an entry,
byte or pressure boundary. The actual transfer still validates term pins.

All groups on the captured roster must qualify. A sibling with work vetoes
the wait. The normal quiet tick applies if a group cannot register. The
existing readiness bit, registration handshake, roster check and remaining
watchdog cover completions before, during or after registration. No
protocol state is read on the producer. The storage future and dispatcher
retain sole responsibility for terminal status and quorum evaluation.
See [CW82–86](../../engineering/Continuous-Write-Pipeline.md).


### Paired dispatch of durable data

The optional [paired dispatch policy](../../engineering/Paired-Dispatch-2026-12-30.md)
acts on the dispatcher after snapshot and retry checks. Only a configured
two-request window with at least 96 KiB is eligible. The replication
session may inspect two contiguous full batches from the durable memory
view. Both must be ordinary data of the current term. They share the
same advertised commit bound. A missing or incompatible second batch
leaves the first send on its ordinary path.

With one slot occupied by a successfully offered full request, the
dispatcher may return the peer to the end of its existing queue. This
does not report progress or hold the worker. The interval starts at
the original tracking time. The window records the last admission
deadline independently of retransmission. A retry cannot extend the
interval. A queued peer prevents a long idle wait. A later pass checks
the then-current window, term and durable log again. Control work,
scheduling and storage barriers can defer the pass itself.

With both slots free, the dispatcher tracks and offers the two requests
in order before moving to the next peer. Each has its own identity,
timeout, offer result and byte accounting. A response still passes
through the normal correlation, durable progress and quorum checks.
Neither an offer nor an expired interval changes the match index. No
additional queue, long-lived payload buffer or per-group worker is used.

### Continuous pairs across dispatch and WAL publication

The experimental [ready pair policy](../../engineering/Continuous-Pair-Readiness-2026-12-30.md)
is off by default. It requires coordinated writes, adaptive ACK tracking,
paired dispatch, a two-request window of at least 96 KiB, and no commit
sharing. The dispatcher's existing queue owns one shared service turn.
A deferred ordinary read permits a single attempt to carry an already
qualified commit on two complete, contiguous batches. The inbox checks
both term and byte budgets under the admission lock before transferring
either batch. Missing credit, a short prefix or priority work leaves the
ordinary commit path available. Snapshot deferral protects the turn. The
next read service pass is still owed after either outcome.

When an exact predecessor reply releases both slots, the dispatcher may
offer both ranges of an active storage publication to that peer. The
operation retains both immutable ranges through completion. Each RPC
still owns its original correlation, retry, timeout and byte accounting.
Only the already durable commit index travels with the requests. A later
ACK cannot change a sealed frame. Local durability, a current-term
majority, durable commit and ordered Apply are still required for a
successful business receipt. A failed storage operation fences the
replica. No peer acknowledgement substitutes for the failed local write.

### Window-aware WAL publication

The optional `hyperraft.experimental.windowPublication` policy is off by default.
See the [controlled benchmark](../../benchmark/analysis/2026-12-31-window-publication/final-report.en.md).
On the leader this policy requires coordinated writes, ready pairs, no
commit sharing and a four-request peer window with a 192 KiB byte budget.
It never changes the configured limit. The measured configuration also
uses the ordinary paced reservation, ordered journal and adaptive ACK path.

* The inbox can transfer a complete third range to a full, unoffered pair.
  During a paced reservation it can instead transfer two complete suffixes
  together behind a full, unoffered head. This checks the pinned term,
  priority work, capacity and 48 KiB per range before transfer. There is
  no waiting for more input. An incomplete or blocked suffix stays queued.
* One immutable publication owns up to three 32-entry DATA ranges. A
  reservation retains the range until submission, stop or rejection. A
  submitted storage command releases its byte credits on completion or
  failure. A single journal publication may cover all three ranges and an
  already qualified older commit. The two-flight split timer has no role
  in a triple. Independent commit persistence remains available.
* After submitting the triple the dispatcher offers each range with its
  own RPC identity and timeout. Continuation requires the exact tracked
  predecessor, matching term, next index, space and no snapshot barrier.
  A peer can receive fewer ranges and catch up after local publication.
  Offering bytes provides no votes. The session retires only a covered
  prefix. Early responses wait for local durability.
* A coordinated follower with this option can claim a full third DATA
  message behind an authorized pair on its existing exclusive storage
  turn. The receiver examines actual queued messages independent of its
  own future leader window. Each message needs a distinct ID, same source,
  same term and exact prefix. Clamp each advertised commit to its own
  matched index before merging. After successful persistence reply to each
  message with its original ID and match bound. Never share an ACK.
* No additional worker or queue is created. The configured peer credit
  ceiling stays authoritative. The current-term majority, read barriers,
  persistent commit, ordered Apply, idempotency and recovery keep their
  existing owners. The wire and disk layouts are unchanged. Restart with
  the option omitted to restore ordinary publication selection.

### Commit eligibility across two replication requests

The optional [credit window](../../engineering/Commit-Credit-Window-2026-12-29.md)
runs only on a coordinated pipeline with adaptive ACK tracking. The
dispatcher gives `PublicationSchedule` one description of an already
durable, same-term pair. The split, end and expiration belong to this
publication only. The application and replication windows remain separate.

When exactly the first half has majority, a reserved or ready successor
exists and current offers could still reach majority for the tail, the
dispatcher may collect a later acknowledgement before choosing a carrier.
It does not offer an early single successor during this interval. The
deadline starts at local collection and is bounded by the observed task
duration, one eighth of the heartbeat interval and eight milliseconds.
Reobserving the split never renews it. No new arrival is required.

The scheduling record grants no votes. An eligible head response follows
ordinary correlation and current-term checks. Expiration, an ineligible
head, loss of the offered quorum or a control barrier returns the decision
to live commit calculation. Only an eligible older prefix may share the
next force. The standalone commit remains available and shutdown drops
the scheduling record. The journal, read barrier and receipt contracts
remain unchanged.

### Follower State scheduling at the turn boundary

In coordinated mode the successful follower continuation records a single
pending State request only for an actual commit advance. The dispatcher
can return force-backed match positions to the original peers and accept
the next replication through the normal inbox before waking State.
`FollowerApplyHandoff` flushes before other inbound work and in the
dispatcher pass's `finally` block even if submission or sending fails.
The ordinary policy still requests State inside the success continuation.
No queued command depends on another incoming RPC. The stripe reads
durable commit progress and owns ordered application. Replication results
are never client receipts. No thread, persistent field, queue, wire
format or application delivery rule changes.

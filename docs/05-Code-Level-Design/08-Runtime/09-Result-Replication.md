# Optional result replication

Authorized by the user's 2026-10-25 write-path implementation request. This is
an optional application execution strategy, not a replacement for ordinary
`Command<R>` replication. Accounts and their rules remain outside Runtime/Core.

## Owners and execution

`PrecomputedLane<C,S,R>` owns one dependent business batch for one application
lane/Group. Its State-pattern stages are Idle, Barrier, Snapshot and Submitted;
the Preparing superclass owns common pre-submission fencing. The application
drives all lanes on shared business workers. Polling never waits for an unfinished
future, uses no dedicated executor, and is guarded against reentrant completion
callbacks. CPU preparation must not be driven from a Raft/Aeron/State worker.

`PrecomputationQueue` owns bounded ingress and active request/byte credits. Its
short monitor never runs business computation. `AppendSettings` supplies the
count, bytes and maximum wait policy; admission time is monotonic. Active credits
remain charged until the batch dependency resolves. Closing explicitly rejects
queued work and closes the active local result slot. Futures cannot resurrect.

`Precomputation<C,S,R>` is the application strategy. `snapshot()` executes on the
registered Group's State stripe and returns immutable/detached committed state.
`prepare(snapshot, requests)` executes on the caller's business worker, performs
ordered COW calculations and returns a `Command<List<R>>`. Application codecs
encode that result command and its per-request results. The corresponding
StateMachine installs results on every replica; it does not repeat preparation.

The Server facade's `precomputedLane` builds this object using its actual Replica
and ApplyCoordinator. The application must supply the strategy backed by the
StateMachine it registered and the same codec used by all replicas. The returned
lane is caller-owned and must be closed before its Server. One entity has one
business lane; cross-entity commands use their common Group lane. Multiple
independent Groups can compute/replicate concurrently. This is not a cross-Group
transaction facility.

## Fences and completion

1. Seal bounded requests; capture the Leader term.
2. Obtain a quorum ReadIndex and wait asynchronously until local apply reaches it.
3. Capture the immutable base on the State stripe, rechecking the term.
4. Compute ordered changes on the isolated copy and encode at most 32 KiB.
5. Reserve one local result slot and submit with `expectedTerm`.
6. The Replica owner rechecks `expectedTerm` before allocating log indices.
7. Normal Raft durability, effective membership quorum and current-term commit
   rules govern the resulting entry. Followers only ACK durable publication.
8. After Leader apply in the captured term, decode the result list and complete
   each request separately. Only then can this lane base another batch on state.

A timeout/cancellation after selection does not prove that the business operation
will not commit. Selected requests may remain part of the business batch and
expiry is `UNKNOWN_OUTCOME`; unsent expired ingress is `TIMEOUT`. A submitted batch
continues to occupy its dependency slot until apply or leadership/lifetime loss,
even if every waiter timed out. Its local encoding slot closes at the deadline.
Every owner poll checks queued deadlines and cancellations independently
of the current flight. Expired ingress credits are returned before callbacks.
When an expiry callback crosses the final deadline, all outstanding selected
waiters receive UNKNOWN_OUTCOME before the local result slot closes. An
unavailable result after Apply also terminates every remaining waiter.
Leadership loss discards isolated preparation. A newly elected Leader repeats
the ReadIndex/apply barrier and cannot reuse an old-term prepared append.

Applications must validate result versions deterministically at committed apply.
An intervening command may invalidate a prepared base. The account example returns
an explicit conflict without changing state; it never reevaluates a debit against
different temporary balances on different replicas. This is optimistic conflict
detection, not a lock shared across replicas.

## Account example contract

The opt-in Benchmark module's `account` package provides COW account overlays,
merged entity changes, base/result entity versions, individual results, business
request identities, complete request/result facts and durable outbox intents.
Later requests read earlier overlay modifications. Committed installation replaces
one immutable State containing accounts, receipts and outbox. Snapshot capture
therefore sees the whole old or whole new batch; Runtime pairs it with appliedIndex.
Receipts/outbox are bounded to 65,536 records in this example; capacity rejection
requires application retention/archival policy for continued production use.

A missing source or destination produces a deterministic CONFLICT with
unavailable values encoded as -1. It cannot change balances or emit an event.
A stale proposal may reuse a committed receipt for the same complete intent
or an exact result already known at preparation. A capacity rejection cannot
inherit another operation's success from a matching ID.

The existing Sink/Kafka delivery protocol remains outside the frozen baseline
([freeze R-05](../../engineering/v1.0-Architecture-Freeze-Review.md)). The example
persists and snapshots outbox intent but does not claim external delivery. No
external I/O runs during preparation or apply.

## Tracing and measurements

`WriteTimeline` emits optional `io.hyperraft.WriteStage` JFR events. Indices are
trace correlation fields, never metric labels. RESERVED/SUBMITTED/DURABLE/SENT/
ACK/COMMITTED/APPLIED/RESPONSE show the actual overlap; PREPARED records business
preparation plus encoding duration. APPLIED is the return of the application
callback; successful RESPONSE additionally requires published applied progress.
Analyze event timestamps and dependencies; overlapping spans cannot be summed.

Physical storage counters and append/queue-wait histograms remain node scoped.
The matched account benchmark uses the same embedded ingress and business
batch size for COMMANDS and RESULTS. It counts business requests and Raft
entries separately, and must not be compared directly to Counter RPC throughput.

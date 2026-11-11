# Bounded striped write-result ownership

> Follow-up: validation and Actions Benchmark are now authorized. See
> [current validation evidence](Write-Pipeline-Validation-2026-11-11.md).
> The source-only status below records the preceding implementation checkpoint.

Status: implementation draft present; all verification and Benchmark NOT RUN at
the user's explicit request. No commit, Actions run, or report regeneration.

## Scope and ownership before implementation

The existing completion decision remains in `WriteReceipt`: durable append must
have completed, Apply progress must be published, the original Leader term must
still be eligible, and the deadline and failure precedence remain unchanged.
State and protocol owners publish infrastructure notifications only.

| Object | Responsibility and owned state |
| --- | --- |
| `WriteCompletionTracker` | Lifecycle facade and fixed stripe routing; no hot global admission or completion monitor. |
| `WriteResultStripe` | One partition's Group registry, serialized admission/retirement, bounded ready-Group scheduling, nearest Group deadlines and callback delivery outside the ownership monitor. |
| `ReadyWriteGroups` | Identity-coalesced ready Groups, at most one reference per registered Group, explicit register/unregister bounds. |
| `WriteDeadlines` | Identity-indexed deadline heap; insert, update and terminal removal take logarithmic time; receipt and Group instances are separate bounded owners. |
| `PendingWrites` | Per-Group receipt credits, deadline index, ready receipt notices and exactly-once retirement. A drain has a fixed work budget. |
| `WriteResultDispatch` | Wake permit and one serial event loop per stripe; execution comes from one shared managed pool, never a per-Group executor. |
| `GroupWrites` | Existing request validation and receipt construction plus explicit admission withdrawal. |
| `ClientRequestPolicy` | Atomically publishes each Group's hosted/typed route in a single concurrent entry; no partially registered pair of sets. |

The composition root reuses `TypedWriteSettings.stateStripes()` as the fixed
result partition count and the existing hosted-Group capacity as its bound. One
managed pool is created through `ExecutorFactory`; all stripe loops share it.
Legacy tracker constructors remain available. The configuration and wire formats
are unchanged.

Compatibility additions are one tracker construction overload with stripe/Group
bounds, one composition-root overload carrying the existing Group bound, and
`WriteCompletionTracker.unhost(GroupId)` for lifecycle admission withdrawal.
Existing tracker constructors and public operations remain available. Manual
`tick()` consumes bounded signaled/expired work; it does not scan pending progress.

## Concurrency, lifecycle and bounds

Admissions, deadline updates and receipt retirement synchronize only their target
stripe. Notifications do not take that monitor: they coalesce their Group into a
separate bounded ready set and wake its worker. A worker handles at most a bounded
number of Groups and receipt events per turn, then executes collected deliveries
outside the stripe monitor. The next deadline comes from the Group index, not a
scan of every hosted Group. Lifecycle registration/unregistration may enumerate
Groups; normal completion does not.

Group withdrawal closes admission at the receipt owner before pending work is
checked. This fences a request which passed the routing policy immediately before
unhosting. Node shutdown first closes admission on every stripe, then retires all
accepted receipts, delivers their terminal outcomes and stops the managed workers.
No accepted work is silently removed, and callbacks cannot block State or protocol
owners. A slow callback can still delay other Groups sharing its result stripe.

Ready receipts remain bounded by held credits; ready Groups are bounded by
registered Groups; each deadline owner has a fixed capacity; delivery lists are
bounded by the per-turn work budget (shutdown is bounded by accepted credits).
Unregister removes any stale ready reference before releasing its Group slot.

## Patterns and compatibility

Use the existing Observer signal and Command delivery patterns. A striped owner
replaces the global monitor, and indexed domain collections own scheduling
invariants. An explicit dispatcher lifecycle replaces ad-hoc booleans. Do not
introduce an event bus, per-Group thread, unbounded executor queue, or public
mutable byte access. Result encoding, result eligibility, deadline values and
original term checks stay in their current owners.

Transport response encoding captures the defensive `body()` copy once rather
than cloning once for its length and again for its content. Public defensive
copy guarantees remain intact; larger cross-module byte ownership changes are
deferred rather than silently weakening those guarantees.

## Verification deferred

Required later: notification races; earlier-deadline wakeups; term/failure/timeout
precedence; group withdrawal racing admission; overload; bounded fairness; blocking
callback isolation across result stripes; shutdown and callback-triggered shutdown;
indexed heap arbitrary deletion/update; encoded result immutability; native RPC
and embedded integration; full existing gates. Tests may be authored in this task
but none may be executed. Performance benefit and correctness acceptance remain
UNVERIFIED until that separate phase is authorized.

Implementation draft includes five unexecuted unit cases for deadline heap
arbitrary deletion, deadline updates, identity semantics/capacity reuse, ready
Group coalescing/fair requeue and stale signals after withdrawal. No test, build,
lint, diff check, gate, Actions, Benchmark or performance-report command has been
run for this draft. The private drain/delivery owner moved from
`WriteCompletionTracker` to `WriteResultStripe`; the finite method probe plan is
updated for that owner and indexed deadline operations. Request-stage event
names and the 1–12 boundaries are unchanged. This observer edit is unexecuted.

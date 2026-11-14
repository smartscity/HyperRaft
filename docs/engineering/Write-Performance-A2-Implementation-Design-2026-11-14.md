# A2 implementation design: endpoint-owned network and Raft duty

Status: **IMPLEMENTED_AND_COMPONENT_INTEGRATION_VERIFIED**. Stage 3 is
`b33988ef6bbee84b1995e94e61802071916162c0`. Final Stage 4 verification passed
Runtime 256, Server 32 and real integration 203 tests, plus the separately
qualified unchanged Transport/Aeron 89 tests (580 unique, no failure/skip).
See the [implementation record](Write-Performance-Five-Implementation-2026-11-14.md).
Full clean/catalog and final hosted Benchmark remain separate; no performance
gain is asserted.

Parent proposal: [write performance plan](Write-Path-Performance-Plan-2026-11-14.md). Owning contracts remain [Runtime Replica](../05-Code-Level-Design/08-Runtime/02-Replica.md), [Transport SPI](../05-Code-Level-Design/06-Transport/01-SPI.md), [Aeron types](../05-Code-Level-Design/07-Transport-Aeron/01-Aeron-Types.md), [write flow](../06-Core-Flows/07-Write-Flow.md), and [package direction](../04-Module-Architecture/13-Package-Map.md). Implementation must update those owners rather than treating this plan as a replacement source of truth.

## 1. Scope and concrete replacement

The current `PeerService.start` starts Replica storage, one peer transport polling task, and a separate Replica dispatcher task on the same node-owned managed executor. The normal account Benchmark constructs real `HyperRaftServer` instances, so changing this assembly path also changes its actual measured engine path.

The selected replacement is **one `ProtocolShard` per existing Server peer endpoint, shared by all Groups on that endpoint**. It replaces the two existing long-running peer/dispatcher tasks with one task on the existing `ServerResources.executor()`. It introduces no executor and no per-Group thread. The three-node, one-JVM Benchmark consequently has three endpoint shards, not one global shard. A process-global registry spanning independently owned Servers is out of scope; there is no static singleton or hidden shared resource lifetime.

The four-worker node protocol/I/O pool remains unchanged. One formerly occupied task slot becomes available to existing work; this resource-topology change must be reported when interpreting results. Disk I/O, State Apply, client RPC and result delivery retain their existing owners. The Aeron MediaDriver/conductor remain separate.

```mermaid
flowchart LR
    subgraph Before[Current endpoint]
        BP[Peer poll task] --> BI[Bounded Replica inbox]
        BI --> BD[Dispatcher task]
        BD --> BO[Bounded outbound queue]
        BO --> BP
    end
    subgraph After[Proposed endpoint]
        AP[Bounded network poll] --> AR[Ready and due Replica turns]
        AR --> AO[Bounded publication attempts]
        AO --> AP
        AR --> AS[Existing asynchronous storage worker]
        AS --> AR
    end
```

The inbound/outbound containers remain where they protect ownership and backpressure. The removed cost is the extra worker handoff between the poll/dispatch cycles, not every queue or every copy.

## 2. Objects, ownership and public compatibility

| Owner | Responsibility | Explicit exclusions |
|---|---|---|
| `DrivenPeerTransport` / Transport | Additive caller-driven capability, preserving `PeerTransport.start/send/sendEncoded/close` | No Runtime/Aeron types in the port |
| `PeerTransportDuty` / Transport | Bounded receive and publication work, next retry/expiry time | No internal long-running task when caller-driven |
| `AeronPeerDuty` / Aeron adapter | Assembler and one Subscription's polling ownership; shared implementation for legacy and driven modes | No Raft state, no application callback execution added here |
| `AeronPeerOutbound` | Existing admission credits, frame leases, original deadlines, bounded fair publication attempts | No second send queue, no retry deadline renewal |
| `ReplicaSchedule` / Runtime | One reusable scheduling identity per registered Replica, ready rotation and bounded due registry | No term/commit decisions, no metric-driven eligibility |
| `ReplicaDispatcher` / Runtime | Compatibility facade and caller-driven scheduler entry | No duplicated scheduler algorithm between modes |
| `ReplicaDispatchGeneration` / Runtime | One execution generation's schedule, mode, active-duty boundary, wake owner and terminal proof | No ownership of Replica storage retirement; no callback may reach a replacement generation |
| `ProtocolShard` / Server | Compose transport duty and Replica duty, own execution/termination proof | No storage I/O, business Apply or result sink execution |
| `PeerService` / Server | Select driven/independent execution strategy and route peer admission | No new Raft state or asynchronous-storage algorithms |
| `HostedReplicas` / Server | Existing routing, registration and retirement identities | No waiting for I/O while holding its roster monitor |

Use Strategy for driven versus independent execution; a small cohesive execution owner should contain mode/lifecycle behavior rather than adding scattered booleans to `PeerService`. Use State transitions in the scheduling identity and reuse existing owner state for timer eligibility. `ProtocolShard` is a Composite of duties, not a new protocol coordinator.

The initial additive SPI is:

```java
public interface DrivenPeerTransport extends PeerTransport {
    PeerTransportDuty openDuty(PeerInbound inbound, Runnable ready);
}

public interface PeerTransportDuty {
    int poll(int fragmentLimit);
    int drain(int attemptLimit);
    long nextDeadlineNanos();
}
```

These signatures are implemented; execution evidence remains separately recorded. Returned counts mean observed progress, not an intention to retry. `Long.MAX_VALUE` means no pending transport deadline. Native handles remain owned and closed by `PeerTransport`; a duty does not independently close another owner's resources. Public SPI Javadoc must state single-caller ownership, positive bounds, failure behavior and lifetime.

`AeronPeerTransport.start(inbound, executor)` uses the same extracted duty inside the legacy polling loop. Caller-driven opening prepares the transport but submits no task. Starting both modes on one active transport is rejected before creating a second poll owner. Other `PeerTransport` implementations remain source/binary compatible and continue through independent execution.

`ReplicaDispatcher` similarly exposes caller-driven open/work/next-deadline operations while retaining its existing `start(ExecutorService)` convenience. Its independent loop uses the same `ReplicaSchedule`. Package-private binding from `ReplicaRuntime` to its scheduling identity avoids expanding the general public Replica API unnecessarily.

### Locked Runtime-to-Server implementation contract

Stage 4 uses these additive `ReplicaDispatcher` methods. This is the agreed implementation boundary:

```java
public void open(Runnable wakeup);
public int doWork(int maxTurns, long deadlineNanos);
public long nextDeadlineNanos(long nowNanos);
public CompletionStage<Void> termination();
public boolean onOwnerThread();
```

The existing constructor, `add(ReplicaRuntime)`, `remove(ReplicaRuntime)`, `start(ExecutorService)` and `close()` remain compatible. No `ReplicaSchedule`, scheduling ticket, protocol timer owner or Aeron type crosses this boundary.

| Method | Server contract | Runtime contract |
|---|---|---|
| `open(wakeup)` | Call once after the initial Replicas have started, before submitting the shard. Supply a stable nonblocking wake callback whose permit survives before the worker starts. | Claim caller-driven mode on a dispatcher that has never opened a generation; submit no task, attach the initial roster and publish one ready turn per Replica. Closing before any generation exists is a no-op. Once driven mode was claimed, neither a second `open` nor any later `start` is allowed, including after failure/close. Partial opening unwinds ticket bindings. |
| `doWork(maxTurns, deadlineNanos)` | Exactly one caller, the endpoint shard. Positive turn limit; absolute `System.nanoTime()` deadline in the same clock domain. | Promote due tickets and run at most the turn allowance. Check the deadline before starting another turn; never interrupt an already-started owner transition. Return the number of turns reporting actual progress, not claims or unsuccessful retries. Remaining ready work is visible through `nextDeadlineNanos`. Concurrent callers are rejected before a second owner step. After close, return zero and start no new claim. |
| `nextDeadlineNanos(nowNanos)` | Read after the cycle and again as needed by the wake/park protocol. Pass a fresh monotonic timestamp. | Return `nowNanos` if a ready ticket exists or a registered timer is due, otherwise the earliest registered due time, otherwise `Long.MAX_VALUE`. Read only scheduler-owned state; never call a Replica or owner while holding the scheduler lock. |
| Existing `add/remove` | Host after Replica startup and before route publication; detach before retirement. The lifecycle owner still owns Replica stop and storage drain. | Add binds one new lifetime ticket and initial readiness. Remove is idempotent, prevents new claims and makes late signals harmless. A turn already claimed may finish. Do not call Replica lifecycle/owner methods under the scheduler lock. |
| `onOwnerThread()` | Detect self-close before any wait; do not infer owner identity from thread names. | Report whether the current thread is this generation's independent worker or active duty caller, without exposing Thread or mutating lifecycle. |
| Existing `close()` | Request dispatcher quiescence before awaiting its proof. Safe from the shard itself; do not wait under a roster lock. | Idempotently stop new claims, detach tickets and wake the owner. Do not wait, join, stop Replica storage or close transport. A currently executing `doWork` may finish its claimed turn. |
| `termination()` | May be obtained before close for the current generation. Await off the shard and outside monitors; do not treat cancellation as exit. Resource teardown captures the applicable generation's proof after requesting its close. | Return a read-only view such as `minimalCompletionStage()` of the current generation's terminal completion; cancellation of a derived future cannot mutate the internal proof. It stays incomplete while that generation is open. After close, complete only when its active `doWork` has exited; in independent `start` mode also wait for that generation's dispatch task to exit. Before any generation exists, return a completed no-task proof. A captured proof never becomes the proof of a future generation. |

Dispatcher termination proves absence of future or active **Replica duty calls**. It does not prove that `ProtocolShard` has exited transport polling/publication, nor that storage or Snapshot cleanup drained. Server keeps the shard execution proof and existing retirement proof separate, and requires all applicable proofs before releasing resources. `termination()` completes normally when exit is proven even if the duty previously failed; `doWork` propagates the original failure to the Server execution owner, which records it and closes admission. Do not convert the propagated failure into a healthy endpoint merely because termination later succeeds.

The compatibility `start(executor)` performs the same schedule/work loop with its own wake owner and terminal-finally proof. Unlike the new driven API, it preserves the existing facade's ability to start after a previous `close`, including `close` before its first start. Restart requires the previous generation's actual exit proof. If it is still terminating, fail explicitly with `prior generation still terminating`; the caller can await the previously captured `termination()` and retry. This prevents the old unsafe overlap in which canceling a Future was treated as proof that a prior owner had stopped. Restarting the dispatcher does not restart a stopped Replica; its lifecycle remains authoritative.

The old Dispatcher public source checked only `running` in `start`; neither owning documents nor existing tests define that facade as single-use. Server's separate `NEW`-only startup contract is therefore not used to silently narrow Dispatcher compatibility. The new `open` has no historical restart promise and intentionally claims a single driven ownership lifetime. Legacy `start` after any driven generation is rejected, so an old driven caller cannot later invoke `doWork` against a replacement generation. Opening driven mode after a legacy generation is also rejected: use a new dispatcher to change execution mode.

`ReplicaDispatcher` retains the copy-on-write Replica roster and a current-generation reference; it delegates generation execution state instead of growing another set of running/stopping/cancelled booleans. `ReplicaDispatchGeneration` owns immutable mode, one `ReplicaSchedule`, an explicit execution state, the single active-duty boundary, the independent task/wake reference where applicable, and its own terminal completion. Each restart creates new tickets and a new proof. Signals bind directly to their generation's ticket, never to `dispatcher.current`; old late callbacks see STOPPED tickets. The independent loop captures its own generation and calls that generation's work method, rather than dereferencing the facade's current generation each cycle. `ReplicaDispatcher.doWork` is the new driven entry and rejects use while the independent mode owns execution.

State modeling is appropriate inside this small execution-generation owner: startup admission, running, stop request and proved exit protect one invariant. Separate per-state classes are unnecessary unless implementation adds further behavior branches; use the explicit finite state plus immutable execution mode, rather than a growing set of lifecycle booleans. Schedule ticket state remains in `ReplicaSchedule`, not in the execution state object. No process registry, general executor manager or second protocol state machine is introduced.

Executor rejection requests close and settles the proven no-task case for that generation. A queued task accepted by the executor is not considered terminated merely because its Future was canceled; either its entry/finally executes or an explicit mutually exclusive task-entry/cancel protocol must prove that it cannot enter. Any Server-independent execution strategy must also observe its execution failure; retaining `start` is API compatibility, not permission to ignore a dead execution lane.

The caller-driven `doWork` implementation follows this lock boundary:

```java
ticket = schedule.claim(now);                 // short scheduler lock only
// No scheduler/roster lock is held below.
worked = ticket.replica().step();             // keep the existing probe entry
nextDue = ticket.replica().nextDeadlineNanos(); // serialized by its owner
alive = ticket.replica().running();
schedule.finish(ticket, worked, nextDue, alive); // short scheduler lock only
```

This is ordering pseudocode, not a requirement to expose new public Replica methods. The new Replica deadline/binding operations stay package-private. `finish` checks the ticket's current lifetime/state: STOPPED discards the result; RESIGNALLED requeues even if the computed deadline was later; only an unchanged RUNNING ticket may use the computed deadline. A producer can hold an owner lock while signaling the scheduler; the scheduler must **never** take that owner lock in the opposite direction. This excludes `step`, deadline calculation, `running`, binding/clearing callbacks and `stop` from its synchronization region. Compute deadlines outside the scheduler lock and resolve the signal-versus-deadline race in `finish`, without losing the signal or publishing a stale timer over it.

## 3. One bounded endpoint cycle

```java
while (execution.running()) {
    int input = transportDuty.poll(inputLimit);
    long ownerPhaseStart = clock.nanoTime();
    int ownerWork = replicaDuty.doWork(replicaLimit, cycleDeadline(ownerPhaseStart));
    int output = transportDuty.drain(outputAttemptLimit);

    // Re-read under the wake/park protocol, not from a stale pre-work snapshot.
    if (!execution.hasRunnableWork()) {
        execution.parkUntil(min(
                clock.nanoTime() + 100_000L,
                replicaDuty.nextDeadlineNanos(clock.nanoTime()),
                transportDuty.nextDeadlineNanos()));
    }
}
```

- Input callbacks decode/admit bounded work and mark the Replica ready. They do not call `ReplicaAgent.step`; protocol execution begins after `controlledPoll` returns.
- The initial Server cycle is `poll(100)` → `doWork(16, ownerPhaseStart + 250_000ns)` → `drain(100)`. The Replica-phase deadline starts after input polling; each already-started Replica turn retains its own existing 250-microsecond/count allowance. The shard checks the shared start-time deadline before starting another turn and does not hard-preempt a running transition. These finite scheduling quotas are implementation bounds, not larger Raft replication windows or append batches.
- Preserve the current input fragment limit initially. Add a bounded output-attempt limit; the existing outbound queue may no longer be drained without an allowance in the shared cycle.
- Preserve the Agent's current completion/ACK/append/turn limits and Stage 1 seal-storage-pump ordering. A shard also limits the number and total start-time budget of Replica turns per cycle. One already-started protocol transition is not forcibly preempted.
- Due Replicas and signaled Replicas both receive service. One hot Replica cannot repeatedly occupy the cycle before another due/ready Replica. Every cycle provides a network opportunity; remaining hot work returns to the tail.
- A completed publication or useful protocol operation counts as progress. A full W1 window, future completion that has not happened, or failed publication attempt does not by itself justify spinning.
- Outbound retries retain their original acceptance deadline. Rotation must let other targets proceed when one target is backpressured. Work left unattempted solely because of the cycle quota remains schedulable; after a bounded pass finds only blocked sends, use a retry deadline rather than immediate perpetual rescheduling.
- UDP arrival does not directly unpark the current application adapter. Keep a requested idle wait cap of 100 microseconds initially. Park until the earliest of that cap, a real protocol deadline and an outbound retry/timeout. App/storage signals may wake earlier. This is a bound on the requested wait, not a guarantee of OS scheduling within 100 microseconds.

No parameter expansion is part of A2: retain W1, entry/byte limits, retry identity, original timeout and durability/commit/Apply semantics.

## 4. Ready identity and due registry

`ReplicaSchedule` owns one reusable ticket per registered Replica. Ready membership is deduplicated; timer membership is also unique. The bound is the current registered roster, not the number of incoming requests. Roster growth is the only reason to grow scheduling storage; neither signals nor turns allocate queue nodes or accumulate stale timer entries.

| State and event | Transition |
|---|---|
| IDLE + signal | Remove its timer identity, append once to ready, become QUEUED |
| QUEUED + signal | Remain QUEUED; coalesce the signal |
| QUEUED + owner claim | Remove from ready, become RUNNING |
| RUNNING + signal | Become RESIGNALLED; do not run recursively |
| RESIGNALLED + owner finish | Append once to ready tail, become QUEUED |
| RUNNING + productive finish or remaining runnable work | Append once to ready tail, become QUEUED |
| RUNNING + no runnable work | Become IDLE; install the owner's next eligible deadline |
| IDLE + due time | Remove timer identity, append once to ready |
| Any state + detach/stop | Become STOPPED; remove queue/timer identities; ignore late signals |

Protect ticket transitions with the scheduler's short synchronization boundary. Do not hold it while running a Replica, calculating an owner's next deadline, checking Replica lifecycle, calling admission/retirement, completing external futures, or invoking a transport method. Calculate the owner deadline outside that lock, then let `finish` resolve it against any intervening signal or detach. A producer records readiness before unparking; the consumer rechecks readiness before parking. A signal during RUNNING or immediately before park must survive.

Use an indexed timer structure or another implementation with one mutable timer identity per ticket. Repeatedly appending immutable timer entries and relying on eventual stale-entry removal is forbidden: a busy Replica could otherwise create unbounded retention. Deadline updates and removal must not require a full idle-Replica scan.

An already-failed Replica is detached from runnable scheduling without failing healthy Groups. Its existing lifecycle still owns rejection and retirement. No second protocol owner may attach to a live ticket. Fixed endpoint assignment does not migrate Groups between threads while they are running.

## 5. Readiness coverage: every external source

Replacing scanning with readiness is unsafe unless all work sources are covered. The table is an implementation checklist, not optional telemetry.

| Source / files | Signal point | State owner retained |
|---|---|---|
| `ReplicaInbox` | Successful peer, append, membership and legacy transfer admission | Existing inbox; peer/control ordering unchanged |
| `OrderedStorageQueue` / `ReplicaStorage` | Completed/failing I/O receipt becomes visible; existing signal is rebound | Existing FIFO receipts and storage callbacks |
| `ReplicaReads` | Successful read admission; cancellation/completion that requires owner cleanup | `ReadIndexCoordinator` / batches |
| `ReplicaTransfers` | Successful typed command admission | Existing transfer command queue and source/target gates |
| `ReplicaGovernance` | Successful governed-command admission | Existing governance command queue/window |
| `FollowerSnapshotFlow` / `SnapshotInstallSession` | Completion of `apply.beginInstall` and `apply.completeInstall` futures, including failure | Snapshot owner still interprets the completed future in `tick` |
| `LeaderSnapshotFlow` / `SnapshotTransferSession` | Publication failure becomes available for retry | Existing session failure marker, interpreted by owner |
| `TransferQuorumProbe` | Its Read future completes/cancels/fails | Probe continuation still executes only in `tick` |
| `GovernedMembershipStep` | Accepted membership result becomes terminal | Existing `complete()` arbitration |
| `ReplicaRuntime.snapshotBaseline` collaboration | The external baseline handoff completes and can change owner scheduling needs | Existing membership/snapshot ownership; signal does not mutate Raft |
| Startup / dynamic host | Owner registration complete | Exactly one initial ready ticket |

Completion callbacks only publish readiness; they must not perform transfer, governance, election, snapshot activation or commit work on producer threads. Subscribe so completion-before-registration and completion-during-registration are both safe. Late callbacks after detach are harmless. Preserve existing admission credits and exactly-once completion; signaling is not a second completion path.

`ReplicaReadySignal` becomes the adapter to a bound scheduling ticket/wake permit. Its existing direct-worker behavior remains available for the compatible independent/manual execution path. Its clear/detach operation releases both the owner reference and scheduling binding. Do not allocate a callback per signal; prebind reusable callbacks at assembly/operation creation.

## 6. Timers remain at their authoritative owners

Each owner exposes its next *eligible* maintenance time or `Long.MAX_VALUE`. `ReplicaProtocol`, `ReplicaReadFlow` and `ReplicaAgent` aggregate these values without copying deadlines into a second protocol state machine. The scheduler stores a scheduling hint, recalculated after owner work or a readiness event; it does not decide when a Raft transition is legal.

| Owner | Required deadline/eligibility |
|---|---|
| `ElectionDeadline` / `ReplicaElection` / `ElectionFlow` | Actual election deadline for an admitted eligible follower/candidate; not an expired historical deadline for a leader, learner or joining fence |
| `LeaderReplicationSession` / `PeerReplicationWindow` / `LeaderReplicationFlow` | Heartbeat and applicable request retry times; preserve the original correlation ID and existing retry qualifications |
| `ReadIndexBatch` / `ReadIndexBatches` / `ReadIndexCoordinator` | Earliest request expiry and open-batch sealing deadline; active and queued batches included |
| `SourceTransferAttempt` / `SourceTransferSlot` / `ReplicaTransferFlow` | Deadline of a currently expirable source/recovery attempt; retired states contribute no old deadline |
| `TransferQuorumProbe` | Pending probe deadline; completion is also a signal |
| `GovernedStepSlot` / `GovernedStepWindow` / `GovernedMembershipStep` | Prepared-step expiry and active confirmation deadlines, using the existing State objects |
| `SnapshotTransferSession` / `LeaderSnapshotFlow` | Waiting chunk retry/expiry, with term and storage eligibility retained |
| `ReplicaStateSampler` | Existing 100 ms state-publication maintenance, distinct from protocol eligibility |
| `AeronPeerOutbound` | Original pending-send expiry plus bounded next retry opportunity |

The existing owner `tick` remains authoritative and must consume or advance a due condition. Returning a due timestamp without scheduling its corresponding retry/action would create a timer busy loop. Conversely, hiding all deadlines while storage is busy would lose read expiry and other work that remains legal during that barrier.

The implemented Snapshot failure path uses one existing heartbeat interval from
each send as bounded failure backoff; it is not aligned to the global heartbeat
phase. Failure completion only records the failure and signals readiness. Both
`retryAfterFailure(now)` and the published retry deadline enforce that backoff,
so continuous outbound rejection cannot create a self-signalling retry loop.
The original chunk acknowledgement timeout remains unchanged. Append deadline
aggregation excludes both peers requiring Snapshot selection and peers already
owned by a Snapshot transfer. It retains their flights until the original ACK,
installation or epoch cleanup rather than clearing accepted ownership to hide
an expired timer.

If an expired action cannot progress until an exclusive I/O barrier leaves, omit that blocked action from immediate readiness and rely on its guaranteed storage completion signal. Continue exposing unrelated eligible deadlines. Membership advancement without a time trigger is woken by its existing commit/ACK/storage/input causes; it must not become a permanently polled pseudo-timer.

There is **no fixed 200-microsecond scan of every Replica as a safety fallback**. Quiet Groups enter the due registry for their actual owner deadlines. The 100-microsecond network poll cap does not imply a full Replica scan at that frequency. Deadline arithmetic must handle `Long.MAX_VALUE` explicitly and use the repository's monotonic-clock conventions.

## 7. Startup, termination proof and unexpected failure

### Startup

1. Start Replica storage on the existing managed resources as today.
2. Bind each Replica readiness ticket and schedule one initial turn. Binding must not lose work admitted during construction/startup.
3. Open the driven transport without submitting a poll task; keep mode/lifecycle ownership explicit.
4. Submit the one endpoint shard task. Successful task admission is distinct from the task's eventual exit.
5. On executor rejection or partial startup failure, close peer admission, detach scheduling, initiate existing Replica retirement and close native transport only after no duty caller can still enter. Aggregate cleanup failures.

Use an explicit execution lifetime (NEW, STARTING, RUNNING, STOPPING, TERMINATED/FAILED or equivalent State model). Keep one terminal completion whose meaning is **the task has exited every poll/turn/drain call**. Complete it from the task's `finally`; a rejected task completes it without ever starting. It is separate from the executor's cancelable `Future`.

### Ordinary close

1. Stop new peer admission and request shard quiescence; publish stop before wake.
2. Prevent new Replica turns. A claimed turn may finish within its existing serialized owner boundary.
3. Await the execution's actual terminal completion from the lifecycle caller, outside all roster/scheduler/transport monitors.
4. Close native transport handles after duty execution has exited; accepted outbound work receives its existing terminal failure/release treatment.
5. Use `HostedReplicas` retirement to stop all Replica lifetimes and await accepted storage/install cleanup off the shard.
6. Only after both execution exit and storage-drain proof may `ServerLifecycle` release managed resources, logs and the hosting lease.

`Future.cancel(true)`, a timed-out wait, and cancellation of a returned completion are not exit/drain proofs. If exit or storage drain is unproven, retain the resources and report failure. `PeerService.storageDrained()` must not silently redefine its meaning; add/check execution termination separately at the lifecycle resource-release gate.

Close invoked from the shard itself requests stop but never joins itself. External close waits for the proof. The independently driven compatibility path retains provider ownership and must use the same dispatcher exit proof where the dispatcher is managed here.

### Unexpected shard failure

- Store the failure and synchronously close the endpoint's admission gate. `PeerService.running()` becomes false; the server cannot continue advertising a healthy peer path.
- Synchronously stop new work for every affected Replica and initiate its existing nonblocking retirement/stop-and-drain path. Reuse the `HostedReplicas` retirement identities so a later ordinary shutdown joins the same operations.
- Do not call `join/get/await` for I/O on the shard. Initiating shutdown is different from waiting for its result. Preserve existing terminal failure callbacks; do not transfer business Apply/result delivery into this lane.
- Complete the execution-exit proof in `finally`. Cleanup/retirement failure is recorded separately; a failed cleanup is not converted into successful drain.
- An exception already contained by `ReplicaAgent` remains a failure of that Replica. Only an unexpected duty/scheduler/execution failure stops the endpoint shard and its affected roster.

## 8. Dynamic host and unhost

Preserve `HostedReplicas` and `ServerReplicaLifecycle` ownership rather than introducing a parallel registry.

**Host:** recovery and Apply/Snapshot registration precede Replica start. Bind its scheduler identity before publishing peer routing. If registration fails, reserve retirement for that exact Replica and start cleanup; no failed lifetime can become routable. Initial readiness must survive the short interval before routing publication.

**Unhost:** withdraw peer routing first, detach its scheduling identity, then start existing retirement outside the roster monitor. Detach prevents future claims; an already-claimed turn is serialized with `ReplicaAgent.stopAndDrain`. Late inbox/I/O/future signals target a STOPPED identity and do nothing. Await retirement off the shard before releasing log/State resources or reusing the Group identity.

**Races:** whole-server stop, shard failure and dynamic unhost must reserve/use the same retirement identity. A newly hosted replacement gets a new scheduling identity; old signals cannot revive it. Do not wait for turn exit while holding `HostedReplicas`' monitor: a poll callback may need that monitor for routing.

## 9. Publication evidence without moving old markers

Keep `WriteTimeline.SENT` at its old location and keep the existing `H_PUBLICATION` call-span meaning. Neither is an actual Aeron publication timestamp. Add a separate opt-in event immediately after `AeronFrameSender.trySend` returns a positive position, before frame cleanup and completion dispatch. Its meaning is **local publication acceptance**, not wire transmission, delivery, durability, quorum or Apply.

Actual publication is observed by the **Benchmark-only agent hook on the existing `AeronFrameSender` path**. Do not add a production publication observer, trace ticket, diagnostic field to `PendingSend`, or reference to a new diagnostic class. The Benchmark owner is implementing this hook independently. A2 preserves that hook's method/result boundary: positive return after claim commit or accepted offer, before outbound frame cleanup and future completion. Agent-disabled production has no new publication-probe work.

The Runtime diagnostic advice already observes `ReplicaPeerChannel.replicate(peer, id, Replication)`. Keep its source/group/term/index and peer correlation available to the Benchmark owner. Accepted frame/attempt correlation and bounded recording retention belong to that diagnostic implementation, not to Raft or Transport production state. Ambiguous/missing mapping, term resets or retry identity mismatches remain UNKNOWN; never combine samples from different attempts.

Do not label a future `whenComplete` timestamp as the exact publication time: frame cleanup and completion dispatch already precede it. Do not move the old marker to make position 1+9A appear improved. Publication events supplement the old 1–12 report and must remain optional in the no-probe control.

### Method-level diagnostic handoff

Preserve `ReplicaRuntime.step`, `ReplicaAgent.step`, the current inbox admission/drain methods, storage receipt collection and `ReplicaPeerChannel.replicate` entry points where practicable. If a method is extracted or renamed, update the pinned agent matchers and coverage fixture in the same stage; a missing matched method is not zero elapsed time. New spans are nested/overlapping observations, not extra additive stages.

| Proposed new/extracted method | Old boundary retained | Additional observation for the Benchmark agent |
|---|---|---|
| `AeronPeerDuty.poll` | Existing inbound decode/admit and `ReplicaRuntime.onPeerMessage` / `ReplicaInbox.receive` | Receive duty call span; fragments/backpressure count; parent is the old `AeronPeerTransport.poll` loop |
| `AeronPeerDuty.drain` / bounded `AeronPeerOutbound.drain` | Existing outbound admission, `AeronPeerOutbound.attempt`, `AeronFrameSender.trySend/claim/offer` | Output duty call span and quota boundary; actual publication hook remains on sender return |
| `ProtocolShard.run` / `doCycle` | Existing protocol/transport method boundaries inside the cycle | Cycle and park/wake spans; do not assign the entire cycle to one request |
| `ReplicaDispatcher.doWork` | Existing `ReplicaRuntime.step → ReplicaAgent.step` span | Scheduler call span and count of claimed turns |
| `ReplicaDispatchGeneration.doWork` | Same actual owner-step path in both execution modes | Generation-specific duty span/identity; do not double-count its enclosing Dispatcher call |
| `ReplicaSchedule.signal` | Existing ingress/storage readiness source | Ready publication timestamp keyed to scheduler/Replica lifetime; repeated signal coalescing |
| `ReplicaSchedule.claim` | Existing Replica step entry | Ready-to-claim queue residence, distinct from actual step execution |
| `ReplicaSchedule.finish` | Existing Replica step completion | Requeue versus timer-wait decision; productive final pump remains visible |
| `ReplicaSchedule` timer update/due promotion | Existing owner timer/heartbeat/election checks | Scheduled due versus actual claim lateness; eligibility remains owner state, never inferred from the span |
| Caller-driven duty open/close and shard termination | Existing startup/shutdown gates | Lifecycle evidence only; exclude these from steady-state per-request latency |

The names above are the design vocabulary; the Stage 4 implementation handoff must list exact final class/method signatures against the committed diff. A proposed name must not be installed in an agent and assumed to have matched. Preserve old marker semantics, add coverage assertions for new owners, and verify successful instrumentation before claiming a complete diagnostic report.

## 10. Exact implementation impact

| Area | Planned files |
|---|---|
| Transport port | New `DrivenPeerTransport`, `PeerTransportDuty`; preserve `PeerTransport` compatibility |
| Aeron duty | New `AeronPeerDuty`; `AeronPeerTransport`, `AeronPeerOutbound` |
| Server execution | New `ProtocolShard` and a small execution strategy owner if needed; `PeerService`, `HostedReplicas`, `ServerLifecycle` |
| Runtime scheduler | New `ReplicaSchedule` and its reusable scheduling identity/timer owner; new `ReplicaDispatchGeneration`; `ReplicaDispatcher`, `ReplicaReadySignal`, `ReplicaRuntime`, `ReplicaAgent`, `ReplicaAssembler` |
| Owner aggregation | `ReplicaProtocol`, `ReplicaReadFlow`, `LeadershipProtocol`, `ElectionFlow`, `LeaderReplicationFlow`, `LeaderReplicationSession`, `PeerReplicationWindow` |
| Reads | `ReplicaReads`, `ReadIndexCoordinator`, `ReadIndexBatches`, `ReadIndexBatch` |
| Transfer/governance | `ReplicaTransfers`, `ReplicaTransferFlow`, `TransferQuorumProbe`, `SourceTransferSlot`, `SourceTransferAttempt`, `ReplicaGovernance`, `GovernedMembershipStep`, `GovernedStepWindow`, `GovernedStepSlot` |
| Election/snapshot/state maintenance | `ReplicaElection`, `ElectionDeadline`, `LeaderSnapshotFlow`, `SnapshotTransferSession`, `FollowerSnapshotFlow`, `SnapshotInstallSession`, `ReplicaStateSampler` |
| Diagnostics (Benchmark only) | `SendPathStageAgent`, `SendPathProbe`, pinned method matchers and timeline/coverage fixture updates; reuse the separately implemented actual-publication hook |

This is a responsibility map, not permission to mechanically add methods everywhere. A file can stay unchanged if its existing owner supplies the necessary signal/deadline through a smaller correct collaboration. Any omitted coverage row must have an explicit alternate source of progress, not reliance on the removed scan.

## 11. Test and ownership matrix

| Gate / proposed test | Required assertions | Owner/failure boundary |
|---|---|---|
| `AeronPeerDutyTest` | Caller-driven open submits no poll task; legacy delegates to same duty; second mode/poll owner rejected; bounded fragments/attempts | Native single-caller lifetime |
| Native duty integration | Input admitted then Replica turn then publication attempt in one shard cycle; fragment ABORT retries without duplicate admission | Actual transport/Server composition |
| `ReplicaScheduleTest`: signaling | Before-bind/start, before-park, while QUEUED, while RUNNING, after finish and after detach; no lost signal/duplicate token | Ready state machine |
| `ReplicaScheduleTest`: timers | One timer identity per Replica under repeated update; exact earliest eligible due; remove and stale lifetime safety | Bounded timer ownership |
| `ReplicaDispatcherTest` | Same scheduling behavior in independent and driven modes; productive final pump prevents false idle; close-before-start then start; legacy close/actual-exit/restart; restart rejected while prior turn exits; generation-specific proof and stale callbacks; driven reopen/mode switch rejected; open before dynamic add; queued startup/close | Runtime facade compatibility and one owner per generation |
| Fairness tests | Hot Group, quiet Group, due heartbeat/read timeout and pending output all progress; blocked W1 does not spin | Count/time allowances without safety bypass |
| Reads tests | Admission wakes; batch seals with no later traffic; expiry/cancel progresses while no writes occur | ReadIndex owner deadlines |
| Transfer tests | Typed admission wakes; read completion before/after subscription resumes owner; prepared/catching-up expiry; late completion after stop inert | Source/target/probe ownership |
| Governance tests | Prepare/start/inspect/retire wake; prepared expiry; membership-result completion; no stale callback after retirement | Existing window and unique terminal result |
| Follower snapshot tests | FREEZING and RESTORING State futures wake owner on success/failure; storage-exclusive ordering retained; stop drains activation | Snapshot activation lifecycle |
| Leader snapshot tests | Send failure and chunk timeout become schedulable; no retry identity change; stale-term signal cannot reopen session | Existing transfer session |
| Timer barrier tests | Exclusive I/O blocks only ineligible due actions; eligible read expiry remains serviced; completed I/O wakes blocked work | No expired-timer spin or hidden deadlines |
| `ProtocolShardTest`: idle | Requested park at most 100 microseconds; earlier owner/transport deadline wins; incoming admission signal shortens wait | Controlled clock/park seam, no wall-clock SLA |
| `ProtocolShardTest`: failure | Startup rejection, poll exception, scheduler exception, drain exception; admission closes immediately; no I/O join on shard | Exit proof distinct from drain proof |
| Lifecycle tests | Close during poll/turn/drain; native close only after execution exit; timed-out/cancelled wait does not release resources | Server-owned resource safety |
| Dynamic hosting tests | Add before routing publication; unhost during claimed turn; stop/unhost/failure share retirement; old signal cannot target replacement | `HostedReplicas` identity |
| `PeerServiceTest` | Production selects driven Aeron capability; legacy provider remains usable; one real shard task replaces two existing tasks | No unused abstraction/Benchmark-only branch |
| Slow work isolation | Held storage force, slow State Apply and slow result sink do not execute on the shard | Existing off-lane owners retained |
| Publication/coverage tests | Benchmark hook records only positive trySend; old SENT/H_PUBLICATION unchanged; retry identity accounting; new duty/scheduler methods actually matched; production has no new diagnostic hook/state | Evidence not protocol authority |
| `ArchitectureBoundaryTest` | Update source ownership assertions for extracted generation/duty classes; retain bounded ingress before owner step, Transport/Runtime dependency direction and managed shared execution checks | Do not keep unused code or old strings merely to satisfy assertions tied to earlier file locations |

Extend existing `ReplicaReadySignalTest`, `ReplicaAgentTurnProgressTest`, `ReadIndexCoordinatorTest`, `TransferGatesTest`, `FollowerSnapshotLifecycleTest`, `LeaderSnapshotLifecycleTest`, `AeronFramePublicationTest`, `AeronOfferDisciplineTest` and real Server hosting tests where they already own the fixture. Add focused new tests for scheduler/shard state and lifecycle rather than duplicating broad protocol suites.

Tests must exercise actual ingress and completion owners with the full-scan loop absent. Fake work counters alone cannot establish readiness coverage. Keep native transport tests separate from deterministic clock/park tests; do not turn timing-sensitive unit assertions into a performance claim.

## 12. Implementation and acceptance sequence

1. Review and update additive SPI/lifecycle/ownership contracts. Confirm Stage 3's storage resources remain isolated and drained through their existing owner.
2. Extract the shared Aeron duty and implement bounded output attempts; retain legacy driver behavior and tests.
3. Implement the typed ready/timer scheduler and wire every readiness/deadline source above; validate in the independent dispatcher path.
4. Wire real `PeerService`/`HostedReplicas` composition and termination/retirement proof; select the driven Aeron path in production.
5. Hand off exact new method signatures to the Benchmark owner; retain its separate publication hook and validate correlation/instrumentation coverage without production diagnostic additions.
6. Run scoped tests, required integration/build gates, Architecture Review and Design Pattern Review before Stage 4 commit. Report exact executed evidence and any unrun broader scope.
7. Final authorized Actions runs compare baseline, isolated stages, combined H and J with existing business/durability/window/batch conditions. Require no-probe E2E Mean/P99, CPU/op and allocation/op; preserve old reports and bilingual 1–12/substeps. Diagnose continuous 1+9A plus actual publication without adding overlapping intervals or P99s.

No gain is preassigned to A2. The adoption gate remains H Mean/P99 no worse than J under the selected workload, followed by the separate Mean ≤ J/2 and P99 ≤ J target. Correct scheduling tests establish lifecycle/progress properties, not the performance target.

## 13. Design-task delivery

The initial design-only task changed no production/test code and ran no tests. Stage 4 has since been authorized after Stage 3 verification and is being implemented in parallel by the assigned Runtime, Transport and Server owners. Tests, build, Benchmark and implementation acceptance remain **NOT RUN** at this document update. Final review must reconcile complete owner-timer coverage, stop/admission ordering and diagnostic correlation against the tested code snapshot.

## Server lifecycle refinement during implementation review

Independent review identified that joining the dispatcher while holding either
the execution-strategy monitor or the public Server monitor could deadlock an
owner callback that reenters close. The implementation therefore uses short
lifecycle state claims and waits outside monitors. `PeerTransportRelease` owns
one native release attempt, while `ServerLifetime` owns initialization, close
claim/completion and entered dynamic-hosting operations. `ServerLifecycle`
remains the composition orchestrator, rather than accumulating implicit booleans.

Public lifecycle methods no longer hold the facade monitor across shutdown.
Existing ensure/destroy operations stay serial and acquire an explicit lifetime
admission before changing hosting; stop refuses later admission and drains
entered operations before resource release. Protocol-owner and hosting-callback
close requests are finalized on the existing bounded administration executor;
a queued finalizer that loses the close claim must not wait for the external
closer, because that closer may be draining the same executor. A startup callback
close is finalized after initialization. No new thread/pool is introduced.

Direct execution-strategy close during its own initialization requests stop and
returns; the external lifecycle owner completes actual release. Provider-close
reentry cannot join its own release result. Independent Dispatcher termination
is observed: unexpected exit stops admission and begins retirement, with an
explicit generic failure because the existing exit-proof port intentionally
does not expose the original worker exception. These changes do not move Raft,
commit/Apply decisions or storage ownership into the lifecycle objects.

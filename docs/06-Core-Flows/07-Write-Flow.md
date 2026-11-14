# Write flow

This is the current typed Client write path. Owning APIs and wire schemas are
in the Server, Runtime, Transport, and Storage class designs; this flow records
ordering only.

```mermaid
sequenceDiagram
    participant App as Application
    participant Client as HyperRaftClient / ClientWrites
    participant Rpc as Aeron Client RPC
    participant Server as WriteCompletionTracker / GroupWrites
    participant Replica as Replica Agent
    participant Log as FileLogStorage
    participant State as ApplyCoordinator / StateStripe
    participant Machine as StateMachine

    App->>Client: execute(GroupId, Command<R>)
    Client->>Rpc: bounded WriteRequest offer
    Rpc->>Server: decoded request
    Server->>Server: reserve receipt and local result credit
    Server->>Replica: admit into bounded append mailbox
    Replica->>Replica: seal count/byte/time bounded batch; bind each result slot
    par Local durability
        Replica->>Log: append(List) and publish durable batch boundary
    and Eligible peers
        Replica->>Replica: send bounded immutable accepted or durable prefix
    end
    Replica->>Replica: release send window on valid ACK; qualify commit by durable quorum
    Replica->>Log: persist eligible commit progress
    Replica->>State: submit committed index
    State->>Machine: apply committed Command in log order
    Machine-->>State: stable business R
    State->>State: encode only for eligible local waiter
    State-->>Server: applied progress and encoded local result
    Server-->>Rpc: typed WriteResponse after commit and Leader apply
    Rpc-->>Client: correlated response
    Client-->>App: business R
```

The local append is asynchronous relative to the Replica Agent. Logical indices
are reserved by the protocol owner, while an ordered storage queue coalesces and
persists accepted batches on shared workers without owner collection between
batches. Durable `lastIndex` remains the recovery and local-voter boundary.
Replication can use the bounded accepted-memory prefix while local append is in flight,
while eligible same-term ACK observations may proceed during classified storage
work; quorum progress remains capped by local durability. Term/vote persistence
precedes write admission. Replication and commit obey the current-term quorum rule. A follower rejects a write with
a Leader hint and does not append it. The bounded Server receipt remains
until success, typed failure, timeout, leadership loss, or shutdown; each
terminal path releases its credit. A sent write whose response is lost is
ambiguous and returns `UNKNOWN_OUTCOME` without automatic resend. Under BOOTSTRAP, a request known not to have been sent may retry within its
deadline; NONE permits one target attempt. An expired or ineligible local waiter
does not cancel committed business apply. Result encoding failure is distinct
from apply failure. See the [typed-result review](../engineering/Typed-Write-Result-Review.md). No Sink delivery
runs in this baseline.

Result subscriptions are installed before the Server rereads original-term,
running-Leader and Apply-failure eligibility. A successful local append without
application publication does not wake a receipt for a premature result check;
append failure and publication still do. Publication memory bridges late
subscription, and later progress can signal again after an earlier invalidation
notice was consumed. Server-owned notices coalesce pending signals; the terminal
decision still validates the complete original outcome rule. Earliest-deadline
wakeup remains independent of result readiness.

A failure while registering local completion after append was attempted returns
`UNKNOWN_OUTCOME` after local waiting resources are released. It is not evidence
that the write was rejected before admission. Accepted append and committed Apply
are not cancelled. Callbacks remain outside State/protocol workers and the Server
admission monitor. Term/deadline checks apply at the terminal decision; this adds
no later sink-execution deadline guarantee.

For normal completion the result owner retires one terminal receipt, returns its
credit, leaves the admission monitor and delivers its response before retiring the
next receipt. Both ready and expired receipts obey this rule. Remaining ready
receipts are signalled through the existing coalesced Group mailbox; the 64-receipt
examination and 16-Group turn budgets still bound each turn. After every callback
the owner checks that the same Group remains registered. A callback-triggered stop
preserves the already decided result and completes other undecided waiters under
the existing shutdown rule; it does not cancel their committed Apply.

## Batching and optional result replication

Ordinary commands share storage batches without requiring business changes. The
Disruptor-backed append mailbox drains available backlog into at most 32 entries
and 48 KiB including record envelopes. The default adds zero intentional wait.
`AppendSettings.maxWait` uses monotonic admission time when explicitly configured.
The storage queue retains at most AppendSettings.capacity entries and
AppendSettings.queuedBytes, including completions not yet consumed by the owner;
ingress has a separate bound. Admission uses remaining count/byte credits.
Shared storage workers combine adjacent compatible commands and persist them in
order, yielding after eight physical operations. A commit can queue between
appends once the durable quorum qualifies; its notification remains owner-only.
Queued peer/control work suppresses fresh append refill before exclusive barriers.
The accepted-log owner retains immutable entries and their term until the owner
collects their append completion. Validated remote ACKs free sending capacity
independently of local disk progress, but only locally durable progress can enter
commit qualification. Reservation alone remains insufficient for commit or Apply.
Per-entry result slots preserve the correct business
result through storage-side coalescing. A shared storage force does not create cross-entry atomicity.

A separate optional [result replication lane](../05-Code-Level-Design/08-Runtime/09-Result-Replication.md)
performs ordered COW business preparation, produces one result command per business
batch and returns individual results after committed apply. Business batching,
replication batching and storage batching are separate boundaries. Neither this
extension nor the historical Deprecated label removes the batching objective.

The 2026-11-11 storage revision uses a versioned guard and bounded metadata
journal, while retaining legacy readers in the new implementation. An ordinary
same-segment append forces data then its journal metadata record; an eligible
commit forces its own metadata record before publication. Bounded checkpoints,
rotation, conflict truncation and snapshots retain their additional ordered
operations. Old binaries reject an upgraded metadata guard. These costs are not
repeated per entry in an ordinary batch. See the owning
[storage format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).

The Replica owner collects a bounded batch of completions and eligible queue-head
ACKs, coalesces repeated commit/replication requests, and bounds append refill.
The owner first seals qualified commit and peer-send intentions, then closes the
storage submission scope and starts an idle consumer, then performs the final
replication encoding/send pass. Already-running consumers continue autonomously.
This preserves bounded same-turn fusion without making idle append startup wait
for the final network handoff; it adds no fixed batching delay.
The implementation is NOT_VERIFIED: no build, tests or new Benchmark were run
for the [2026-11-11 revision](../engineering/Write-Pipeline-Implementation-2026-11-11.md).

The Server peer endpoint now composes bounded Aeron receive, ready/due Replica
turns and bounded publication attempts in one shared protocol task. Received
messages are admitted first; the Replica owner executes after native polling
returns. Producers publish readiness before waking that task. Storage workers
and State Apply remain asynchronous and independent. This removes the separate
peer-to-dispatcher worker handoff without bypassing queues, durable ACK rules,
commit qualification or business-result eligibility. The owning execution and
shutdown contracts are in the [Server design](../05-Code-Level-Design/10-Server/01-Server.md)
and [Runtime Replica design](../05-Code-Level-Design/08-Runtime/02-Replica.md).

Replication timeouts retransmit the same immutable request and correlation ID.
A configured bounded window of pending batches is retained per effective peer until ACK, conflict response,
snapshot progress or leadership loss. A retry cannot discard a delayed durable
ACK merely by replacing its ID. Success remains capped by the request's sent
boundary and local durable log; stale responses cannot rewind newer progress.

## Deprecated historical design

> **Deprecated** as current design. See [current write ordering](#write-flow) and
> [current commit ownership](../05-Code-Level-Design/03-Consensus/03-Commit.md).
> The historical policy sketch below does not define a current API.

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Deprecated historical sketch; current contracts are linked above</summary>

# Write Flow

## Goal

Validate one Command from Client submission to commit and StateMachine apply.

```mermaid
sequenceDiagram
    participant B as Business Caller
    participant C as HyperRaftClient
    participant R as ClientRouter
    participant CM as ConnectionManager
    participant RPC as RpcClient
    participant CC as Client Connection
    participant SC as Server Connection
    participant SRPC as RpcServer
    participant G as Group Leader Replica Runtime
    participant ST as StorageCoordinator
    participant LS as LogStorage
    participant RP as LeaderReplication / peer RPC
    participant CP as CommitPolicy
    participant SE as StateExecutor
    participant SM as StateMachine
    participant SR as SinkRuntime

    B->>C: execute(groupId, command)
    C->>C: pin active Registry snapshot
    C->>R: selectWrite(groupId, Registry)
    R-->>C: current clusterId and Leader nodeId
    C->>CM: requireConnected(nodeId, Registry Endpoint)
    CM-->>C: RpcClient bound to existing Connection
    C->>RPC: request(Request<Command> with MessageHeader(requestId, clusterId, groupId), timeout)
    RPC->>CC: send(encoded Request byte[])
    CC->>SC: transport delivers complete message
    SC-->>SRPC: receive() Request byte[] decode
    SRPC->>G: handle Request<Command>

    G->>ST: append(LogEntry) on storage execution path
    ST->>LS: append to segmented WAL buffer
    LS->>LS: write buffered batch to OS page cache
    opt StorageConfig.sync() is true
        ST->>LS: sync batch via fdatasync/fsync
    end
    LS-->>ST: local append completion at configured boundary
    ST-->>G: local append completion
    G->>RP: replicate to effective peers
    RP-->>G: eligible peer append ACKs at configured boundary
    G->>CP: evaluate(currentTerm, commitIndex, matches, GroupMembership)
    CP-->>G: CommitDecision

    G->>SE: apply(stateMachine, command)
    SE->>SM: apply(command)
    SM-->>SE: stable business R

    G-->>SRPC: Response<R>
    SRPC->>SC: send(encoded Response byte[])
    SC->>CC: transport delivers complete message
    CC-->>RPC: receive() Response byte[]
    RPC-->>C: match requestId and complete future
    C-->>B: business R

    G->>SR: accept(groupId, applied LogEntry)
```

## Validate

- Initial current Group state and active connection availability.
- `NOT_LEADER` or a changed Group assignment refreshes `ClientRouter` state before bounded retry.
- Committed write with lost response.
- Retry / deduplication semantics.
- Registry supplies Cluster/Node topology only. `ClientRouter` owns current Group/Replica routing state; `ConnectionManager` owns cached connections and their associated RPC clients. RPC encodes/decodes and matches responses; each `Connection` only moves complete byte arrays on an existing channel.
- `MessageHeader.clusterId` and the selected Leader `nodeId` come from one pinned Router state. The Server validates that Cluster and its own leadership; missing or inconsistent current information fails the request. Desired Placement is not proof of current Membership or Leader.
- The Request uses `MessageHeader(requestId, clusterId, groupId)` with a non-null GroupId; `Request` has no separate scope field.
- `append` enters the segmented WAL buffer, is written to the OS page cache, and then follows the configured sync boundary. When `StorageConfig.sync()` is true, Storage may batch appended records and completes the durability boundary only after `fdatasync`/`fsync` succeeds. This is not a claim of one sync call per entry. With `sync = false`, append ACK is not a durable sync ACK. Append ACK, quorum commit, StateMachine apply, and Sink delivery are distinct milestones. Storage I/O is asynchronous to Hot Path Agents; the sequence arrows describe completion ordering, not blocking calls.
- StateMachine only changes business state. After apply, `SinkRuntime.accept(groupId, entry)` derives Command Derived Output from the applied Command and its Group/log position, then creates or replays Delivery Records. StateMachine has no output-publishing API.
- `LeaderReplication` owns the Replication payload and peer-progress rules; Runtime owns the peer RPC handoff. `CommitPolicy` evaluates the resulting matches. These are the owning class contracts behind the diagram's replication and commit steps.


Active implementation ordering: bounded local result-slot admission precedes append submission.
LeaderAppendFlow binds the reserved slot to exact index/term/payload before storage can publish
the entry. State apply computes R on every replica, and only the matching live local slot encodes
it. ApplyGroup advances appliedIndex and publishes batch progress after normal apply,
then signals the reserved result mailbox. A shared Server result worker consumes that notice
and checks the published boundary and original Leader term before success. Append completion
and role/term/lifecycle changes also signal the receipt. The worker sleeps until a notification
or the nearest deadline; it does not scan commit/Apply progress. RPC and embedded normal writes
share this terminal decision, with separate response sinks. Timeout, step-down or close releases only local waiting
state. Already committed apply continues. Late completion cannot resurrect a closed slot.

</details>

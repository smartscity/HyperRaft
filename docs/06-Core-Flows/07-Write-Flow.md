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
    Replica->>Replica: seal bounded batch and bind each result slot
    par Local durability
        Replica->>Log: append after any predecessor commit and publish durable batch
    and Eligible caught-up peers
        Replica->>Replica: send immutable reserved batch
    end
    Replica->>Replica: qualify current-term majority within durable last index
    Replica->>Log: persist commit separately or with a later append
    Log-->>Replica: durable commit
    Replica->>State: submit committed index
    State->>Machine: apply committed Command in log order
    Machine-->>State: stable business R
    State->>State: encode only for eligible local waiter
    State-->>Server: applied progress and encoded local result
    Server-->>Rpc: typed WriteResponse after commit and Leader apply
    Rpc-->>Client: correlated response
    Client-->>App: business R
```

The Replica Agent can send one full batch during persistence of the
preceding tail commit. The [reservation owner](../05-Code-Level-Design/08-Runtime/02-Replica.md#one-batch-behind-a-tail-commit)
retains its indices and waits for successful predecessor publication before
local append. An early ACK cannot lift the durable `lastIndex` boundary.
When a full batch is already queued, the [same publication](../05-Code-Level-Design/08-Runtime/02-Replica.md#commit-during-an-append)
can advance the older commit without committing the new entries. No extra
coalescing timer is used. Term and vote persistence precede admission.
Replication and commit obey the current-term quorum rule. A follower rejects a write with
a Leader hint and does not append it. The bounded Server receipt remains
until success, typed failure, timeout, leadership loss, or shutdown; each
terminal path releases its credit. A sent write whose response is lost is
ambiguous and returns `UNKNOWN_OUTCOME` without automatic resend. Under BOOTSTRAP, a request known not to have been sent may retry within its
deadline; NONE permits one target attempt. An expired or ineligible local waiter
does not cancel committed business apply. Result encoding failure is distinct
from apply failure. See the [typed-result review](../engineering/Typed-Write-Result-Review.md). No Sink delivery
runs in this baseline.

## Batching and optional result replication

Ordinary commands share storage batches without requiring business changes. The
Disruptor-backed append mailbox drains available backlog into at most 32 entries
and 48 KiB including record envelopes. The default adds zero intentional wait.
`AppendSettings.maxWait` uses monotonic admission time when explicitly configured.
Normally one list crosses Runtime and Storage. Per-entry result slots preserve the correct
business result. A shared storage force does not create cross-entry atomicity.

With the [optional write pipeline](../05-Code-Level-Design/08-Runtime/02-Replica.md#shared-publication-pipeline),
the dispatcher can reserve one full successor during a monotone append.
The [lookahead options](../03-Configuration/02-Cluster-And-Node.md#lookahead-and-worker-wakeups)
allow at most two reserved logical batches and permit early offers
during a stable tail commit. A second batch arriving later needs the
same active first request and spare peer credit. Local append still
waits for predecessor durability.
Once the worker is free, two already eligible logical batches can share one
physical publication. The peer window still accounts for each data RPC.
One qualified older prefix can share this publication. An isolated commit
never waits for new client traffic. Followers can combine consecutive
requests already at the inbox head and must acknowledge each separately.
The [optional scheduling policies](../03-Configuration/02-Cluster-And-Node.md#write-scheduling-experiments)
adjust admission timing, batch eligibility and idle polling. Neither a
successful local offer nor a pacing timeout supplies a vote.

With the [optional read and replication policies](../03-Configuration/02-Cluster-And-Node.md#committed-reads-and-paired-replication),
equal replication bodies can share encoding within a send loop. A
completed paired append can consume additional eligible queued replies.
The State worker can then retrieve a hot committed range while retaining
the individual index, execution, error and local result boundary for
each entry. These choices are independent.

The [replica dispatcher](../05-Code-Level-Design/08-Runtime/02-Replica.md)
can also reuse its handlers and copy immutable log payloads straight
into the replication body. With commit carry enabled, one matching
queued tail reply can be handled before transferring an already qualified
commit to a ready successor. The dispatcher submits a standalone commit
if that handoff fails. Neither path waits for a new reply or append.

A separate optional [result replication lane](../05-Code-Level-Design/08-Runtime/09-Result-Replication.md)
performs ordered COW business preparation, produces one result command per business
batch and returns individual results after committed apply. Business batching,
replication batching and storage batching are separate boundaries. Neither this
extension nor the historical Deprecated label removes the batching objective.

In the default v1 layout, a normal same-segment append
batch forces data once, publishes metadata once and forces its directory once.
An eligible older commit may share this publication. A separate advance
still requires its own metadata and directory forces. Rotation,
conflict truncation and snapshots have additional ordered operations. These costs
are not repeated per entry in the ordinary append batch. See the owning
[storage format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).

The experimental [publication journal](../05-Code-Level-Design/05-Storage/08-Publication-Journal.md)
samples an eligible older commit before the combined write. One successful
force covers the ordinary batch and its descriptor. A commit that cannot
share this force advances independently, even with no subsequent traffic.
Neither local durability nor follower acknowledgement can advance early.
Checkpoints add segment and metadata work. The quorum, Apply and result
delivery conditions above are identical for both layouts.

Replication timeouts retransmit the same immutable request and correlation ID.
The configured window bounds pending data batches per peer. The default
retains one until ACK, conflict response, snapshot progress or leadership loss. A retry cannot discard a delayed durable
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
it. ApplyGroup advances appliedIndex after normal apply; the RPC poller checks that boundary and
the original Leader term before success. Timeout, step-down or close releases only local waiting
state. Already committed apply continues. Late completion cannot resurrect a closed slot.

</details>

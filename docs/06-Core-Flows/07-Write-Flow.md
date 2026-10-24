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
    Server->>Replica: bind exact LogEntry before durable append
    Replica->>Log: durable local append
    Replica->>Replica: replicate and advance commit by quorum
    Replica->>State: submit committed index
    State->>Machine: apply committed Command in log order
    Machine-->>State: stable business R
    State->>State: encode only for eligible local waiter
    State-->>Server: applied progress and encoded local result
    Server-->>Rpc: typed WriteResponse after commit and Leader apply
    Rpc-->>Client: correlated response
    Client-->>App: business R
```

The local append is asynchronous relative to the Replica Agent; replication
and commit obey the current-term quorum rule. A follower rejects a write with
a Leader hint and does not append it. The bounded Server receipt remains
until success, typed failure, timeout, leadership loss, or shutdown; each
terminal path releases its credit. A sent write whose response is lost is
ambiguous and returns `UNKNOWN_OUTCOME` without automatic resend. Under BOOTSTRAP, a request known not to have been sent may retry within its
deadline; NONE permits one target attempt. An expired or ineligible local waiter
does not cancel committed business apply. Result encoding failure is distinct
from apply failure. See the [typed-result review](../engineering/Typed-Write-Result-Review.md). No Sink delivery
runs in this baseline.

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

# HyperRaftClient

## Current application API

`HyperRaftClient.builder()` configures Cluster ID, Discovery,
`AeronTransportConfig`, Command/Query codecs, optional bootstrap Nodes and
reply Endpoint, timeout and bounded inflight limits. ClientAssembler validates
ClientConfiguration and constructs ClientRouter, AeronClientChannel,
ClientOperations and ClientSession; the session starts its shared poller at
assembly. There is no separate public start method or generic connection cache.

```java
public <R> CompletionStage<R> execute(GroupId groupId, Command<R> command);
public <R> CompletionStage<R> execute(GroupId groupId, Command<R> command, Duration timeout);
public <R> CompletionStage<R> query(GroupId groupId, Query<R> query);
public <R> CompletionStage<R> query(GroupId groupId, Query<R> query, ReadConsistency consistency);
public <R> CompletionStage<R> query(GroupId groupId, Query<R> query,
        ReadConsistency consistency, Duration timeout);
```

Execute returns the business R after successful commit and Leader apply;
business rejection can be R, while framework failures remain typed WriteFailure.
There is no implicit extra query or WriteResult receipt return. Query defaults
to LINEARIZABLE; LOCAL may read stale applied state. The builder defaults to a
five-second timeout, BOOTSTRAP write retry, and 256 separate write/read credits.
`cachedLeader`, `inflightCount` and `replyEndpoint` remain read-only views.
`close` quiesces request admission, closes the channel, fails pending exchanges
and stops the session's shared RPC and result workers. A reserved delivery
can finish after close returns. The last dequeue allows executor shutdown.

### Correlation and completion

Writes, queries and Control RPCs use one positive ID sequence per Client class
loader. Recreating a Client or reusing a reply endpoint cannot reset it.
Each loader chooses a random origin, so separation across JVM restarts is
probabilistic. The existing frames contain no durable session epoch. These
IDs provide correlation only. Business idempotency remains application-owned.

Each Client reserves bounded delivery capacity before submission. The limit
is the lesser of 65,536 and the sum of its configured read and write bounds
(or the Control pending bound). The RPC poller resolves private futures.
Two managed result workers per Client share callback delivery across Groups.
Synchronous validation and results already complete on return need no handoff.
Backlog saturation and reentry from a callback when both workers are executing
continuations return typed BACKPRESSURE before sending.

Use an application executor for blocking callbacks. Do not wait synchronously
on other Client futures from a completion callback. Blocking both workers can
delay delivery even though the RPC poller continues processing deadlines.
Cancelling a read still releases the original exchange. Cancelling a write
cannot prove rollback.

`Builder.codec(CodecFormat)` defaults to RECORD. Before resource assembly,
`ApplicationCodecs` resolves the paired Command/Query strategies. SBE discovers
application mappings through SPI; explicit legacy codec overrides conflict with
SBE selection. [Codec configuration](../../03-Configuration/12-Application-Codec.md)
owns the selection and deployment contract. No selection branch enters request
processing, and Core command/query APIs are unchanged.

## Routing and retry

ClientRouter uses Discovery topology and bootstrap nodes, then learns Leader
hints from responses. This is not an authoritative Group-move publication
protocol. BOOTSTRAP allows finite retries after NOT_LEADER or an offer known
not to have succeeded. NONE allows one selected target attempt. Both forbid
automatic resend after a successful but ambiguous offer: a lost write result
is UNKNOWN_OUTCOME. Reads retain their separate retry/deadline behavior and
never silently downgrade consistency. ClientRequests owns credits until one
terminal completion.

An accepted channel submission is unresolved even before its offer-completion
callback arrives: the local offer can succeed before that callback runs.
Timeout or shutdown in this window remains `UNKNOWN_OUTCOME`. An explicit
exceptional send completion proves no offer succeeded and permits the existing
finite retry policy; a late completion cannot reopen a terminal exchange.

## Approved test-hook cleanup

The two public facade hooks and two ClientOperations forwarding methods were
removed under the [specific user approval](../../engineering/v1.0-DESIGN_CHANGE_REQUIRED-Client-Test-Hooks.md).
The generic typed-result API was retained. The lost-response Gates use a
test-owned Aeron callback fixture; production requests always process received
responses through their bounded exchanges. Current evidence is in the
[local continuation report](../../engineering/Local-Continuation-2026-10-15.md).

The open routing-source and timeout questions in the retained proposal concern
its future generic API. They do not make the implemented builder/default-timeout
contract undecided, and this alignment does not approve those future choices.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# Active typed write result update (2026-10-09)

`<R> CompletionStage<R> execute(GroupId, Command<R>)` and its timeout overload return
business R directly. Framework failures remain typed WriteFailure. Business REJECTED is
framework SUCCESS. WriteResult receipt callers must migrate to business values; diagnostics
remain the source of log index/term. No implicit extra query is performed.

`WriteRetryPolicy.BOOTSTRAP` preserves bounded pre-append routing retries by default.
`WriteRetryPolicy.NONE` offers to one selected node once, returning NOT_LEADER or send failure
without another attempt. Both policies forbid resending successfully offered ambiguous writes.
The builder exposes the policy; finite bootstrap retry is explicit rather than a hidden load-runner loop.

## Approved test-hook cleanup (2026-10-15)

The separate user approval on 2026-10-13 covers removal of the two public
`HyperRaftClient.dropNext...ForTesting` methods and their two public
`ClientOperations` forwarding methods. The cleanup already exists in commit
`121dc8f` on the Observability worktree. This continuation applies that same
decision to the local typed-result implementation; it does not change the
generic execute contract, retry policy, write wire, or persistence formats.

`LostResponseClient` in integration-test code owns one-shot response loss at
real Aeron callbacks, using the existing bounded production exchanges and
managed poller. Production Client classes contain no response-drop state.
The exact compatibility decision and validation scope are recorded in
[the review](../../engineering/v1.0-DESIGN_CHANGE_REQUIRED-Client-Test-Hooks.md).

# HyperRaftClient

## Typed write and Query MVP contract

The current stage exposes asynchronous `execute(GroupId, Command)` and `execute(GroupId, Command, Duration)` with a single application `CommandCodec` (defaulting to deterministic record encoding). A Client is configured for one Cluster, its Discovery Registry supplies bootstrap Node endpoints, and a Group-local runtime cache learns the Leader from successful responses and `NOT_LEADER` hints. This bootstrap route does not establish future Group placement or Group-move semantics.

The Client bounds in-flight writes and gives each request an ID for correlation only. It retries when a Server explicitly returns `NOT_LEADER` before append, or when an Aeron offer never succeeded. After an offer succeeds, lost response, timeout, connection loss, or Leader step-down is `UNKNOWN_OUTCOME`; the Client never automatically resends the Command. A successful response requires Majority commit and successful Leader apply. Server pending writes are bounded per Group, and shutdown completes them without claiming success. The Client and Server exchange binary write frames on Aeron streams separate from peer Raft traffic; the transport frame carries a Client reply endpoint while the logical WriteRequest header contains requestId, clusterId, and groupId. The active wire version and size limits are owned by the write codec implementation.

A bootstrap Server that does not host the requested Group also returns `NOT_LEADER` without a hint and without appending. This lets the Client continue its finite bootstrap probe; it does not grant the bootstrap node any routing authority.

The current Client also exposes asynchronous `query(GroupId, Query<R>)`, `query(GroupId, Query<R>, ReadConsistency)`, and the overload with a `Duration` timeout. The default policy is `LINEARIZABLE`; `LOCAL` may use a ready Follower and may be stale. Query requests have separate bounded in-flight credit from writes. The Client encodes a Query once, sends its remaining relative timeout budget, enforces its own deadline, discards late responses, and may retry a failed read after an explicit leadership or Group routing rejection. It does not downgrade `LINEARIZABLE` to `LOCAL`. Server execution and timeout ownership are specified in the [Server contract](../10-Server/01-Server.md), and the wire field layout is specified in the [Query RPC contract](../06-Transport/03-Message-Codec-Handler.md).

The generic `TransportClient`, `Control`, and `PayloadCodec<T>` sketches below describe later phases and are not part of this MVP.

```java
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.command.MembershipChange;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.transport.client.TransportClient;
import io.hyperraft.transport.rpc.RpcClient;
import io.hyperraft.transport.rpc.codec.ProtocolCodec;
import io.hyperraft.transport.rpc.codec.PayloadCodec;
import io.hyperraft.transport.spi.TransportConfig;
import java.time.Duration;
import java.util.Collection;
import java.util.concurrent.CompletionStage;

// io.hyperraft.client
public final class HyperRaftClient implements AutoCloseable {
    private final HyperRaftDiscovery discovery;
    private final ClientRouter router;
    private final ConnectionManager connectionManager;
    private final TransportClient transportClient;

    public static HyperRaftClient create(
            HyperRaftDiscovery discovery,
            TransportConfig transport,
            Collection<PayloadCodec<?>> applicationPayloadCodecs);

    public void start();

    public <R> CompletionStage<R> execute(
            GroupId groupId,
            Command<R> command);

    public <R> CompletionStage<R> query(
            GroupId groupId,
            Query<R> query,
            ReadConsistency consistency);

    public ControlClient control();

    @Override
    public void close();
}

// package-private Client implementation components
final class ClientRouter {
    record Selection(ClusterId clusterId, NodeId nodeId) {}
    Selection selectWrite(GroupId groupId, Registry registry);
    Selection selectQuery(GroupId groupId, ReadConsistency consistency, Registry registry);
}

final class ConnectionManager implements AutoCloseable {
    private final TransportClient transportClient;
    private final ProtocolCodec codec;
    CompletionStage<Void> connectRegistered(Registry registry);
    RpcClient requireConnected(NodeId nodeId, Endpoint endpoint);
    void connectionFailed(NodeId nodeId, Endpoint endpoint, RpcClient failed);
    @Override public void close();
}

public interface RetryPolicy {
    boolean shouldRetry(int attempt, Throwable failure);
    Duration nextDelay(int attempt);
}

public interface ControlClient {
    CompletionStage<Void> changeMembership(GroupId groupId, MembershipChange change);
    CompletionStage<Void> transferLeadership(GroupId groupId, NodeId targetNodeId);
}
```

`HyperRaftClient` is the only public business Client entry point. The caller supplies `HyperRaftDiscovery`, the selected strongly typed `TransportConfig`, and codecs for its concrete Command/Query/query-result payloads directly. Client assembly builds one `ProtocolCodec`, which includes framework Core payload codecs; duplicate type IDs or Java types fail creation. An unregistered concrete business type fails its affected request before transport send. The existing `ControlClient` management API remains available. `ClientRouter` and `ConnectionManager` are internal to `io.hyperraft.client`, not new public SPIs.

`create(discovery, transport, applicationPayloadCodecs)` selects the unique `TransportProvider<C extends TransportConfig>` named by `transport.provider()` and creates one `TransportClient`. The generic provider contract and default Aeron choice stay as defined in [Transport SPI](../06-Transport/01-SPI.md). Provider mismatch fails creation. The registry never holds Aeron stream IDs, MTU settings, application payload codecs, or a `TransportConfig` property map.

`start()` reads one current Registry topology snapshot, validates Cluster/Node references and provider compatibility, and asks `ConnectionManager.connectRegistered(registry)` to call `TransportClient.connect(endpoint)` for its Nodes with bounded concurrency. For each returned `Connection`, the Manager creates exactly one `RpcClient(connection, codec)` and starts its receive loop before publishing that Node as ready. The Manager caches the connection and its associated RPC client against the NodeId and Endpoint from that Registry snapshot. It returns only after all required local connections are active; failed or partial startup closes acquired connections and leaves the Client unavailable. Local connection readiness does not guarantee remote reachability. Requests never create Transport instances, connections, or per-request RPC clients.

For a request, the Client reads its internal Router's current Group state and an **already active** Registry topology snapshot. It does not fetch remote Discovery data or connect on the request path. `ClientRouter` chooses a Group Replica Node based on request type, `ReadConsistency`, and that state. Its package-private, transient `Selection` keeps the selected `ClusterId` and `NodeId` from **one pinned Router state**; this is not a public Route model or Registry entry. The Client finds that Node's Endpoint in the pinned Registry snapshot, then `ConnectionManager.requireConnected(nodeId, endpoint)` supplies the RPC client already bound to its active `Connection`. The Client builds `MessageHeader(requestId, clusterId, groupId)` from that same selection and calls `RpcClient.request(request, timeout)`. RPC registers the pending ID, encodes the Request, sends the bytes, and matches the decoded Response. Missing Group assignment, unavailable selected role, incompatible provider, or absent connection fails closed rather than guessing from desired Placement. The Router validates selected Nodes against Registry topology before use.

`LINEARIZABLE` queries select the Group's observed Leader and still pass the Server's ReadIndex barrier. `LOCAL` queries may select a ready Replica; they may return stale state. Writes and management changes requiring Group leadership select the observed Leader. Router role observations are hints only: the receiving Server validates its effective Membership, local Replica role, and Cluster before serving. On `NOT_LEADER`, a changed Group assignment, or a channel failure, the Client refreshes Router state and retries only within the existing retry policy; a committed write with a lost response remains ambiguous and is not reported as rolled back.

`ClientRouter` atomically replaces its per-Group current Cluster and Replica selection state when that Group moves or leadership changes. A Registry snapshot never stores those dynamic facts. Background topology reconciliation reads `discovery.registry()`, asks `ConnectionManager` to connect newly referenced or changed Endpoints, then atomically publishes the new active Registry snapshot. Existing connections and their RPC clients are reused; obsolete pairs are closed after in-flight requests release them. On a transport connection failure, `connectionFailed` invalidates only the matching cached pair and the Manager schedules bounded reconnection; protocol responses such as `NOT_LEADER` do not invalidate a healthy connection. Callers retry only under the existing retry policy. Reconciliation and connection work use bounded work on a shared scheduling facility, never a thread or pool per Group. `close()` stops admitting work, completes or fails accepted requests according to the existing shutdown contract, then closes RPC clients, connections, and their low-level channel resources. A local RPC timeout fails the future but does not assert that an in-flight write was rolled back.

## Open routing-source decision

The current documents do not define how `ClientRouter` obtains the first current `GroupId -> ClusterId` assignment and per-Group Replica observations, or how it receives an authoritative Group-move update. The existing [protocol envelope](../02-Core/09-Protocol.md) defines no Group route lookup request or response. Until the Control Plane publication path or a Server lookup protocol is selected, a Client may establish connections but must not claim that it can route an unknown Group. This is an API/protocol design decision, not a Registry responsibility.

## Open request-timeout source

`RpcClient.request` requires an attempt `Duration`, but the current public `execute`/`query` signatures and configuration documents do not define where Client obtains that duration. The RPC boundary and local timeout semantics are fixed here; a default or caller deadline must be approved before implementing Client request scheduling. No per-Group timer thread or undocumented timeout constant is implied.

```mermaid
classDiagram
    class HyperRaftDiscovery {
        <<interface>>
        +registry() Registry
    }
    class HyperRaftClient {
        +create(HyperRaftDiscovery, TransportConfig, Collection~PayloadCodec~)
        +start()
        +execute(GroupId, Command)
        +query(GroupId, Query, ReadConsistency)
        +close()
    }
    class ClientRouter
    class ConnectionManager
    class TransportClient
    class Connection
    class RpcClient
    class ProtocolCodec
    class PayloadCodec {
        <<interface>>
    }
    HyperRaftClient --> HyperRaftDiscovery : reads registry
    HyperRaftClient --> ClientRouter : selects Node
    HyperRaftClient --> ConnectionManager : requires active RPC client
    ConnectionManager --> TransportClient : connect(Endpoint)
    TransportClient --> Connection : creates
    ConnectionManager --> RpcClient : one per Connection
    RpcClient --> ProtocolCodec : encode / decode
    ProtocolCodec --> PayloadCodec : registered payloads
    RpcClient --> Connection : send / receive byte[]
    HyperRaftClient --> RpcClient : request(Request, timeout)
```

</details>

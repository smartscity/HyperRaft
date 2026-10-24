# Client / Server

The current `RpcOutbound` owner limits each poll cycle to 64 offer attempts.
Backpressured/disconnected offers retain their admission and rotate to the
tail. Only successful or terminal offers count as progress for the poller's
idle decision, so retries alone do not force a busy loop. A successful offer
still completes outside the queue monitor; callers must treat a pending send
as potentially delivered. This changes neither RPC framing nor success semantics.

The Typed Write MVP uses the existing Aeron provider with a dedicated bounded write RPC request/response stream pair. Its logical request carries requestId, clusterId, groupId, and opaque Command payload; an outer transport frame carries the reply Endpoint. A response carries requestId, status, optional Leader hint, and successful log index/term. The generic connection interfaces below remain the later transport design.

```java
// io.hyperraft.transport.client
public interface TransportClient {
    CompletionStage<Connection> connect(Endpoint endpoint);
}

// io.hyperraft.transport.connection
public interface Connection extends AutoCloseable {
    CompletionStage<Void> send(byte[] message);
    CompletionStage<byte[]> receive();
    @Override void close();
}

// io.hyperraft.transport.server
public interface TransportServer {
    void start();
    CompletionStage<Connection> accept();
    void stop();
    Endpoint endpoint();
}
```

`Endpoint` uses the shared Core type:

```text
io.hyperraft.core.endpoint.Endpoint
```

Both `TransportClient.connect(Endpoint)` and `TransportServer.endpoint()` use that exact Core type. `io.hyperraft.discovery.HyperRaftDiscovery.registry()` supplies Core `Node(NodeId, Endpoint)` topology to Client and Server/Runtime; Transport consumes only the selected Endpoint and does not own discovery or registry settings. `hyperraft-transport` does not define another `Endpoint` or depend on Discovery.

The selected `Endpoint` is supplied to `TransportClient.connect(Endpoint)` by the connection owner, outside `MessageHeader`. The header contains `requestId`, `clusterId`, and nullable `groupId` only. `Connection` sends on that selected Endpoint; it does not choose a target or inspect the bytes for a header.

`connect(endpoint)` creates an active local provider connection asynchronously and returns it. It neither caches connections nor reads Registry, performs Node discovery, coordinates startup, or selects a route. Completion means the local connection can be used; it does not prove remote liveness. The Client's `ConnectionManager` decides when to connect or reconnect, caches returned `Connection` objects by the selected Node/Endpoint, and closes them after in-flight use ends. Runtime's existing peer connection owner follows the same ownership rule for replication. A request uses an existing connection and never invokes `connect` on its hot path.

One `byte[]` represents exactly one **complete encoded protocol message**, independent of transport framing. `send(message)` must preserve the caller's bytes until its returned stage completes; the caller must not mutate them before then. Normal completion means the provider accepted the message locally, not that the remote side received, committed, applied, or answered it. `receive()` completes with an independently owned array for the next complete message. At most one `receive()` may be outstanding per `Connection`; a second concurrent call fails. Send admission and received-message buffering are bounded by both message count and total bytes; an oversized message fails rather than allocating without limit. Failure, overflow, or close fails outstanding operations rather than silently dropping admitted data. `close()` is idempotent, releases native handles, and fails pending sends/receives. Transport does not decode `Request`/`Response`, match `requestId`, or apply RPC timeouts.

`TransportServer.start()` binds the provider listener. Each `accept()` asynchronously returns the next inbound logical `Connection`; at most one `accept()` is outstanding. The accept queue is bounded, and `stop()` fails pending accepts and closes accepted connections owned by the Server. An adapter may represent a long-lived peer session or a single HTTP request as a logical connection. The RPC server owns the accept/receive loop and starts the TransportServer only after hosted Replicas are ready. Neither `accept()` nor `receive()` creates a dedicated thread per Group.

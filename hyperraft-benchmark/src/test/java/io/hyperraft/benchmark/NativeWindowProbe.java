package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Status;
import com.alipay.sofa.jraft.rpc.RaftClientService;
import com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesRequest;
import com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesResponse;
import com.alipay.sofa.jraft.rpc.RpcResponseClosure;
import com.alipay.sofa.jraft.rpc.RpcResponseClosureAdapter;
import com.alipay.sofa.jraft.util.ThreadId;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import io.hyperraft.transport.peer.PeerTransport;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;

/**
 * Test-only ACK gate around unchanged native senders and real network/storage.
 *
 * <p>No request is delayed or rejected. Only successful data acknowledgements are
 * retained; empty heartbeats/probes and failures pass through. Installation uses
 * each existing protocol owner's lock. Release calls delegates outside this
 * object's monitor, and closing always releases accepted acknowledgements.
 */
final class NativeWindowProbe implements AutoCloseable {
    record Range(long term, long first, long last) {}

    record PeerSnapshot(List<Range> ranges, int acknowledgements, int retries,
                        int heartbeats, int probes, int maxEntries, int maxBodyBytes) {}

    private static final class Peer {
        private final Map<Range, Long> ranges = new LinkedHashMap<>();
        private final Map<Long, Range> requests = new LinkedHashMap<>();
        private int acknowledgements;
        private int retries;
        private int heartbeats;
        private int probes;
        private int maxEntries;
        private int maxBodyBytes;
    }

    private final Map<String, Peer> peers = new LinkedHashMap<>();
    private final List<Runnable> held = new ArrayList<>();
    private final List<java.util.function.Supplier<List<Map<String, Object>>>> nativeBounds = new ArrayList<>();
    private boolean released;
    private long firstDataNanos;
    private Throwable failure;

    synchronized void data(String peer, long id, Range range, int entries, int bodyBytes) {
        if (released) {
            return;
        }
        if (firstDataNanos == 0) {
            firstDataNanos = System.nanoTime();
        }
        Peer observed = peers.computeIfAbsent(peer, ignored -> new Peer());
        if (observed.ranges.putIfAbsent(range, id) != null) {
            observed.retries++;
        }
        observed.requests.put(id, range);
        observed.maxEntries = Math.max(observed.maxEntries, entries);
        observed.maxBodyBytes = Math.max(observed.maxBodyBytes, bodyBytes);
    }

    synchronized void control(String peer, boolean heartbeat) {
        if (!released) {
            Peer observed = peers.computeIfAbsent(peer, ignored -> new Peer());
            if (heartbeat) {
                observed.heartbeats++;
            } else {
                observed.probes++;
            }
        }
    }

    private void acknowledge(String peer, long id, boolean success, Runnable completion) {
        synchronized (this) {
            Peer observed = peers.get(peer);
            if (!released && observed != null && observed.requests.containsKey(id)) {
                if (success) {
                    observed.acknowledgements++;
                    held.add(completion);
                    return;
                }
                failure = new IllegalStateException("native data acknowledgement failed: " + peer);
            }
        }
        completion.run();
    }

    synchronized Map<String, PeerSnapshot> snapshot() {
        var snapshot = new LinkedHashMap<String, PeerSnapshot>();
        peers.forEach((name, peer) -> snapshot.put(name, new PeerSnapshot(
                List.copyOf(peer.ranges.keySet()), peer.acknowledgements, peer.retries,
                peer.heartbeats, peer.probes, peer.maxEntries, peer.maxBodyBytes)));
        return Map.copyOf(snapshot);
    }

    synchronized long firstDataNanos() {
        return firstDataNanos;
    }

    synchronized Throwable failure() {
        return failure;
    }

    /**
     * Reads native refusal under each original owner lock, never under the ACK gate.
     */
    List<Map<String, Object>> nativeBounds() {
        return nativeBounds.stream().flatMap(read -> read.get().stream()).toList();
    }

    /**
     * Reads the accepted replication prefix, including queued but not yet forced entries.
     */
    long hyperraftAcceptedIndex(HyperRaftServer server, io.hyperraft.core.identity.GroupId group) {
        Object agent = field(server.replica(group), "agent");
        synchronized (agent) {
            Object flow = field(field(agent, "protocol"), "leader");
            var accepted = (java.util.NavigableMap<?, ?>) field(field(flow, "accepted"), "entries");
            var log = (io.hyperraft.storage.log.LogStorage) field(field(agent, "storage"), "log");
            return accepted.isEmpty() ? log.lastIndex() : Math.max(log.lastIndex(), (long) accepted.lastKey());
        }
    }

    @Override
    public void close() {
        List<Runnable> releasing;
        synchronized (this) {
            released = true;
            releasing = List.copyOf(held);
            held.clear();
        }
        releasing.forEach(Runnable::run);
    }

    /**
     * Decorates the existing channel, without replacing its owner or transport duty.
     */
    void attachHyperRaft(HyperRaftServer server, io.hyperraft.core.identity.GroupId group) {
        Object agent = field(server.replica(group), "agent");
        synchronized (agent) {
            Object flow = field(field(agent, "protocol"), "leader");
            Object channel = field(flow, "peers");
            Object session = field(flow, "session");
            if (server.view(group).role() == io.hyperraft.consensus.leadership.ReplicaRole.LEADER) {
                nativeBounds.add(() -> {
                    synchronized (agent) {
                        var bounds = new ArrayList<Map<String, Object>>();
                        ((Map<?, ?>) field(session, "windows")).forEach((peer, window) -> bounds.add(
                                Map.of("peer", peer.toString(), "nativeInflights",
                                        ((Map<?, ?>) field(window, "requests")).size(),
                                        "allowsNextData", invoke(window, "canSend"))));
                        return List.copyOf(bounds);
                    }
                });
            }
            PeerTransport original = (PeerTransport) field(channel, "transport");
            String local = server.config().node().endpoint().toString();
            setField(channel, "transport", new PeerTransport() {
                @Override
                public void start(PeerInbound inbound, Executor executor) {
                    throw new AssertionError("test decorator does not own transport lifetime");
                }

                @Override
                public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
                    if (message.type() == MessageType.REPLICATION_RESULT) {
                        var result = RaftPeerCodec.replicationResult(message.payload());
                        var published = new CompletableFuture<Void>();
                        acknowledge(local, message.requestId(), result.success(), () -> {
                            original.send(target, message).whenComplete((ignored, failed) -> {
                                if (failed == null) {
                                    published.complete(null);
                                } else {
                                    published.completeExceptionally(failed);
                                }
                            });
                        });
                        return published;
                    }
                    return original.send(target, message);
                }

                @Override
                public CompletionStage<Void> sendEncoded(Endpoint target, PeerProtocolCodec.Encoding encoding) {
                    PeerMessage message = encoding.toMessage();
                    if (message.type() == MessageType.REPLICATION) {
                        var request = RaftPeerCodec.replication(message.payload());
                        if (request.entries().isEmpty()) {
                            control(target.toString(), !tracked(session, message.requestId()));
                        } else {
                            long first = request.entries().getFirst().index();
                            long last = request.entries().getLast().index();
                            int body = request.entries().stream().mapToInt(entry -> entry.payloadLength()).sum();
                            data(target.toString(), message.requestId(),
                                    new Range(request.term(), first, last), request.entries().size(), body);
                        }
                    }
                    return original.sendEncoded(target, encoding);
                }

                @Override
                public void close() {
                    throw new AssertionError("test decorator does not own transport lifetime");
                }
            });
        }
    }

    private static boolean tracked(Object session, long id) {
        for (Object window : ((Map<?, ?>) field(session, "windows")).values()) {
            if (((Map<?, ?>) field(window, "requests")).containsKey(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Wraps native RPC completion only; the library's own Replicator still sends.
     */
    @SuppressWarnings("unchecked")
    void attachJraft(JraftAccountReplica leader) {
        Object group = field(leader.node(), "replicatorGroup");
        Map<?, ThreadId> replicators = (Map<?, ThreadId>) field(group, "replicatorMap");
        if (replicators.size() != 2) {
            throw new AssertionError("expected two live native follower replicators");
        }
        for (ThreadId id : replicators.values()) {
            Object replicator = id.lock();
            if (replicator == null) {
                throw new AssertionError("native replicator stopped during fixture installation");
            }
            try {
                RaftClientService original = (RaftClientService) field(replicator, "rpcService");
                var decorated = Proxy.newProxyInstance(RaftClientService.class.getClassLoader(),
                        new Class<?>[] {RaftClientService.class}, (proxy, method, arguments) -> {
                            Object[] forwarded = arguments;
                            if (method.getName().equals("appendEntries")) {
                                AppendEntriesRequest request = (AppendEntriesRequest) arguments[1];
                                String peer = arguments[0].toString();
                                if (request.getEntriesCount() == 0) {
                                    control(peer, (int) arguments[2] >= 0);
                                } else {
                                    long first = request.getPrevLogIndex() + 1;
                                    long last = request.getPrevLogIndex() + request.getEntriesCount();
                                    data(peer, first, new Range(request.getTerm(), first, last),
                                            request.getEntriesCount(), request.getData().size());
                                    var done = (RpcResponseClosure<AppendEntriesResponse>) arguments[3];
                                    forwarded = arguments.clone();
                                    forwarded[3] = new RpcResponseClosureAdapter<AppendEntriesResponse>() {
                                        @Override
                                        public void run(Status status) {
                                            AppendEntriesResponse response = getResponse();
                                            acknowledge(peer, first, status.isOk() && response != null
                                                    && response.getSuccess(), () -> {
                                                        done.setResponse(response);
                                                        done.run(status);
                                                    });
                                        }
                                    };
                                }
                            }
                            try {
                                return method.invoke(original, forwarded);
                            } catch (InvocationTargetException failed) {
                                throw failed.getCause();
                            }
                        });
                setField(replicator, "rpcService", decorated);
                nativeBounds.add(() -> {
                    Object owner = id.lock();
                    if (owner == null) {
                        throw new AssertionError("native replicator stopped before window qualification");
                    }
                    try {
                        long next = (long) invoke(owner, "getNextSendIndex");
                        return List.of(Map.of("peer", field(field(owner, "options"), "peerId").toString(),
                                "nativeInflights", ((java.util.Collection<?>) field(owner, "inflights")).size(),
                                "allowsNextData", next >= 0, "getNextSendIndex", next));
                    } finally {
                        id.unlock();
                    }
                });
            } finally {
                id.unlock();
            }
        }
    }

    static Object field(Object owner, String name) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError("native fixture field changed: " + owner.getClass() + "." + name, failed);
        }
    }

    private static Object invoke(Object owner, String name) {
        try {
            var method = owner.getClass().getDeclaredMethod(name);
            method.setAccessible(true);
            return method.invoke(owner);
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError("native window predicate changed: " + name, failed);
        }
    }

    private static void setField(Object owner, String name, Object value) {
        try {
            var field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(owner, value);
        } catch (ReflectiveOperationException failed) {
            throw new AssertionError("cannot install native test decorator: " + name, failed);
        }
    }
}

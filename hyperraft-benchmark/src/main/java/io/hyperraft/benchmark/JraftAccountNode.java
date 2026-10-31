package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.entity.PeerId;
import com.alipay.sofa.jraft.rpc.RaftRpcServerFactory;
import com.alipay.sofa.jraft.rpc.RpcServer;
import io.hyperraft.core.identity.GroupId;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.benchmark.account.AccountCodec;

/**
 * Owns one native listener and the replicas sharing that node endpoint.
 *
 * <p>The iteration thread alone changes lifecycle. RPC workers resolve the
 * concurrently published registry without owning replicas. Stopping one Group
 * joins its service, removes its route and retains its durable files.
 * Node close stops the listener once and attempts to join every owned replica.
 */
final class JraftAccountNode implements AutoCloseable {
    private final Path root;
    private final PeerId peer;
    private final List<PeerId> peers;
    private final List<GroupId> groups;
    private final RpcServer rpc;
    private final Map<GroupId, JraftAccountReplica> replicas = new ConcurrentHashMap<>();
    private final long balance;
    private final CommandCodec codec;
    private boolean closed;

    JraftAccountNode(Path root, PeerId peer, List<PeerId> peers,
            List<GroupId> groups, long balance, CommandCodec codec) {
        this.balance = balance;
        this.codec = codec;
        this.root = root;
        this.peer = peer;
        this.peers = List.copyOf(peers);
        this.groups = List.copyOf(groups);
        rpc = RaftRpcServerFactory.createRaftRpcServer(peer.getEndpoint());
        try {
            if (!rpc.init(null)) {
                throw new IllegalStateException("JRaft listener initialization failed");
            }
            for (GroupId group : groups) {
                start(group);
            }
        } catch (RuntimeException failure) {
            try {
                close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    JraftAccountNode(Path root, PeerId peer, List<PeerId> peers, long balance) {
        this(root, peer, peers, List.of(new GroupId("group-1")), balance, new AccountCodec());
    }

    JraftAccountReplica replica(GroupId group) {
        return replicas.get(group);
    }

    void start(GroupId group) {
        if (closed || !groups.contains(group) || replicas.containsKey(group)) {
            throw new IllegalStateException("closed node, unknown or already running Group");
        }
        try {
            Path directory = Files.createDirectories(root.resolve(group.value()));
            replicas.put(group, new JraftAccountReplica(directory, peer, peers, balance, group, rpc, codec));
        } catch (IOException failure) {
            throw new UncheckedIOException("cannot create Group directory", failure);
        }
    }

    void stop(GroupId group) {
        var replica = replicas.get(group);
        if (replica == null) {
            throw new IllegalArgumentException("Group is not running");
        }
        // Keep ownership if join fails so node cleanup still attempts every replica.
        replica.close();
        replicas.remove(group, replica);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        var failures = new ArrayList<RuntimeException>();
        try {
            if (rpc.isStarted()) {
                rpc.shutdown();
            }
        } catch (RuntimeException failure) {
            failures.add(failure);
        }
        for (var replica : replicas.values()) {
            try {
                replica.close();
            } catch (RuntimeException failure) {
                failures.add(failure);
            }
        }
        if (!failures.isEmpty()) {
            var failure = new IllegalStateException("JRaft node cleanup incomplete");
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
        replicas.clear();
    }
}

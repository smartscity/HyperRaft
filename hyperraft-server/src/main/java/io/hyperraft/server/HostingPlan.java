package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.file.FileReplicaHostingCatalog;
import io.hyperraft.storage.file.FileReplicaHostingCatalog.HostingSeed;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Owns one catalog snapshot and the resources acquired during Server assembly.
 *
 * <p>The assembly thread records one release per acquired handle, bounded by
 * the hosted Groups and the fixed Server resources. Handoff disarms rollback.
 * A failed assembly releases handles in reverse order, leaving durable history
 * and the caller's business objects intact.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
final class HostingPlan implements AutoCloseable {
    @Getter(AccessLevel.PACKAGE)
    @Accessors(fluent = true)
    private final FileReplicaHostingCatalog catalog;
    private final Map<GroupId, HostingSeed> seeds;
    private final ArrayDeque<Runnable> rollback = new ArrayDeque<>();

    /**
     * Captures both the bootstrap membership and admission floor once per Group.
     */
    static HostingPlan open(ServerConfig config, Set<GroupId> typed, boolean supportsDynamicTyped) {
        var catalog = config.governance() == null
                ? new FileReplicaHostingCatalog(config.storage().directory(), config.node().nodeId())
                : new FileReplicaHostingCatalog(config.storage().directory(), config.clusterId(),
                        config.node().nodeId(), config.governance().authorityId(), config.governance().initialize());
        try {
            var seeds = catalog.initialize(config.groups(), typed);
            for (GroupId group : seeds.keySet()) {
                if (catalog.typed(group) != typed.contains(group)
                        && (!supportsDynamicTyped || config.groups().containsKey(group))) {
                    throw new IllegalArgumentException("typed Group hosting mismatch");
                }
            }
            var plan = new HostingPlan(catalog, seeds);
            plan.onFailure(catalog::close);
            return plan;
        } catch (RuntimeException | Error failure) {
            try {
                catalog.close();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    Set<GroupId> groups() {
        return seeds.keySet();
    }

    HostingSeed seed(GroupId group) {
        return seeds.get(group);
    }

    void onFailure(Runnable release) {
        rollback.push(release);
    }

    void transferOwnership() {
        rollback.clear();
    }

    @Override
    public void close() {
        Throwable failure = null;
        while (!rollback.isEmpty()) {
            try {
                rollback.pop().run();
            } catch (RuntimeException | Error cleanup) {
                if (failure == null) {
                    failure = cleanup;
                } else if (failure != cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
        }
        if (failure instanceof RuntimeException cause) {
            throw cause;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }
}

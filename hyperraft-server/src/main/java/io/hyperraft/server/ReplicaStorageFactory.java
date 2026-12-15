package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.runtime.recovery.RecoveryFailure.Reason;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.file.StorageIoFailure;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogCorruptionFailure;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.FileSnapshotStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Opens the same file layout and I/O instrumentation for startup and dynamic hosting.
 *
 * <p>Dynamic preparation must reserve the State slot before binding a Group's
 * storage observations. Startup opens every log before recovering any Replica.
 */
record ReplicaStorageFactory(ServerConfig config, ServerObservability observability) {
    FileLogStorage open(GroupId group) {
        var node = config.node().nodeId();
        LogIoObserver observer = observability.enabled()
                ? new ObservedLogIo(observability.storageIo()) : LogIoObserver.DISABLED;
        return new FileLogStorage(config.storage().directory(), node, group,
                config.storage().segmentBytes(), TracedLogIo.wrap(observer, node.value(), group.value()));
    }

    LogStorage observe(GroupId group, FileLogStorage log) {
        return observability.enabled()
                ? new ObservedLogStorage(log, observability.registry(),
                        observability.storageSegments().group(group)) : log;
    }

    SnapshotStorage snapshots(GroupId group) {
        return new FileSnapshotStorage(config.storage().directory(), config.node().nodeId(), group);
    }

    /**
     * Maps initial log failures to the public recovery boundary. Dynamic
     * preparation propagates its original storage errors to the hosting owner.
     */
    Map<GroupId, LogStorage> recoverLogs(Set<GroupId> groups) {
        var logs = new LinkedHashMap<GroupId, LogStorage>();
        for (GroupId group : groups) {
            try {
                logs.put(group, observe(group, open(group)));
            } catch (StorageIoFailure failure) {
                throw new RecoveryFailure(Reason.STORAGE_IO_FAILURE, 0, failure);
            } catch (LogCorruptionFailure failure) {
                observability.storageIo().corrupted();
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
            } catch (RuntimeException failure) {
                throw new RecoveryFailure(Reason.LOG_CORRUPTION, 0, failure);
            }
        }
        return logs;
    }
}

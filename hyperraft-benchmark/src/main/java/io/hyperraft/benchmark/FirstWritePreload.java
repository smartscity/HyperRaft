package io.hyperraft.benchmark;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Executes the explicit B experiment's finite class-initialization plan.
 *
 * <p>Both engines share application classes and prepare their own ingress,
 * replication and storage classes. This invokes no codec, computation, request or
 * I/O method. No classpath scan or optional missing-class fallback is allowed.
 * Each invocation returns bounded evidence; it retains no global mutable state.
 */
final class FirstWritePreload {
    private FirstWritePreload() {
    }

    static Map<String, Object> prepare(BenchmarkEngine engine, boolean enabled) throws ClassNotFoundException {
        long started = System.nanoTime();
        List<Map<String, Object>> initialized = new ArrayList<>();
        if (enabled) {
            for (String name : classes(engine)) {
                long before = System.nanoTime();
                Class.forName(name, true, FirstWritePreload.class.getClassLoader());
                initialized.add(Map.of("class", name, "startNanos", before, "endNanos", System.nanoTime()));
            }
        }
        return Map.of("enabled", enabled, "startNanos", started, "endNanos", System.nanoTime(),
                "classes", List.copyOf(initialized), "businessRequests", 0);
    }

    private static List<String> classes(BenchmarkEngine engine) {
        var classes = new ArrayList<String>();
        for (String name : List.of("AccountComputation", "AccountStateMachine", "AccountCodec",
                "AccountCodec$Reader", "AccountCodec$Writer", "AccountHistoryPolicy", "AccountHistoryPolicy$2",
                "ReceiptHistory", "OutboxHistory", "AccountModel$Request", "AccountModel$Result",
                "AccountModel$Status", "AccountModel$Change", "AccountModel$Fact", "AccountModel$Event",
                "AccountModel$Batch", "AccountModel$State")) {
            classes.add("io.hyperraft.benchmark.account." + name);
        }
        if (engine == BenchmarkEngine.HYPERRAFT) {
            classes.add("io.hyperraft.benchmark.HyperRaftNormalLane$Pending");
            for (String name : List.of("ReplicaInbox$Append", "ReplicaInboxWork$Appends",
                    "LeaderLogReservations", "LeaderLogReservations$Batch", "LeaderAppendFlow",
                    "AppendReplicationPlan", "ReplicaStorage", "OrderedStorageQueue",
                    "LeaderReplicationFlow", "ReplicaPeerChannel")) {
                classes.add("io.hyperraft.runtime.replica." + name);
            }
            for (String name : List.of("FileLogStorage", "LogSegment", "LogRecordCodec", "DurableLogMetadata")) {
                classes.add("io.hyperraft.storage.log." + name);
            }
            classes.add("io.hyperraft.storage.file.AtomicStorageFile");
            classes.add("io.hyperraft.storage.file.DurableFileIo$1");
        } else {
            classes.add("io.hyperraft.benchmark.JraftAccountLane$Pending");
            classes.add("io.hyperraft.benchmark.JraftAccountLane$Flight");
            classes.add("io.hyperraft.benchmark.JraftAccountReplica");
            for (String name : List.of("NodeImpl", "NodeImpl$LogEntryAndClosure",
                    "NodeImpl$LogEntryAndClosureHandler", "Replicator", "BallotBox", "FSMCallerImpl")) {
                classes.add("com.alipay.sofa.jraft.core." + name);
            }
            classes.add("com.alipay.sofa.jraft.entity.Task");
            classes.add("com.alipay.sofa.jraft.storage.impl.LogManagerImpl");
            classes.add("com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage");
            classes.add("org.rocksdb.RocksDB");
        }
        return List.copyOf(classes);
    }
}

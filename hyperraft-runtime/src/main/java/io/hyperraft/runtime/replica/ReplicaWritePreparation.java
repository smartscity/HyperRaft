package io.hyperraft.runtime.replica;

import java.lang.invoke.MethodHandles;
import java.util.List;

/**
 * Prepares runtime-owned first-append types before replica admission can start.
 *
 * <p>Assembly invokes this on its caller thread. The finite list only initializes
 * value/work classes: it submits no command, opens no resource and retains no
 * state. The JVM serializes initialization per classloader. A linkage or
 * initialization failure aborts assembly rather than reaching an accepted write.
 */
final class ReplicaWritePreparation {
    private ReplicaWritePreparation() {
    }

    static void initialize() {
        var lookup = MethodHandles.lookup();
        try {
            for (Class<?> type : List.of(ReplicaInbox.Append.class,
                    ReplicaInboxWork.Appends.class, LeaderLogReservations.Batch.class,
                    AppendReplicationPlan.class, AcceptedLeaderLog.class, LeaderProgressBatch.class)) {
                lookup.ensureInitialized(type);
            }
        } catch (IllegalAccessException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}

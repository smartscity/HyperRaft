package io.hyperraft.benchmark.diagnostics;

import com.alipay.sofa.jraft.entity.LogEntry;
import com.alipay.sofa.jraft.rpc.RpcRequests.AppendEntriesResponse;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;

/**
 * Emits scalar account diagnostics without retaining commands or changing execution.
 *
 * <p>The lifecycle owner registers at most three native storage paths. Recording
 * owns event retention; offline analysis owns correlation and rejects missing data.
 */
public final class AccountStageTrace {
    private static final EventType TYPE = EventType.getEventType(StageEvent.class);
    private static final ConcurrentHashMap<String, String> NODES = new ConcurrentHashMap<>();

    private AccountStageTrace() {}

    public static boolean enabled() {
        return TYPE.isEnabled();
    }

    public static synchronized void register(String path, String node) {
        if (NODES.size() >= 3 || NODES.putIfAbsent(path, node) != null) {
            throw new IllegalStateException("diagnostic node registration bounds");
        }
    }

    public static void unregister(String path) {
        NODES.remove(path);
    }

    public static void emit(String stage, String node, long request, long first, long last,
                            long start, long end) {
        if (!enabled()) {
            return;
        }
        var event = new StageEvent();
        event.stage = stage;
        event.node = node;
        event.requestId = request;
        event.firstIndex = first;
        event.lastIndex = last;
        event.startNanos = start;
        event.endNanos = end;
        event.commit();
    }

    public static void point(String stage, String node, long first, long last) {
        long now = System.nanoTime();
        emit(stage, node, 0, first, last, now, now);
    }

    /**
     * Preserves the legacy request marker and adds the schema-v2 batch boundary.
     *
     * <p>The batch timestamp is captured before per-request observation starts.
     * It is meaningful only for {@code MAILBOX_DRAIN}; no protocol state or
     * request object is retained by this observation.
     */
    public static void admission(String stage, long request, long observedAt, long batchDrainedAt) {
        if (!enabled()) {
            return;
        }
        var event = new StageEvent();
        event.stage = stage;
        event.node = "";
        event.requestId = request;
        event.startNanos = observedAt;
        event.endNanos = observedAt;
        event.admissionSchema = 2;
        event.batchDrainedNanos = batchDrainedAt;
        event.commit();
    }

    public static void accept(Object storage, List<LogEntry> entries) throws ReflectiveOperationException {
        if (!enabled()) {
            return;
        }
        String node = storageNode(storage);
        long now = System.nanoTime();
        for (LogEntry entry : entries) {
            long request = request(entry.getData());
            if (request > 0) {
                emit("ACCEPT", node, request, 0, 0, now, now);
            }
        }
    }

    public static IoSpan io(String path, List<LogEntry> entries) {
        if (!enabled() || entries.isEmpty()) {
            return null;
        }
        String node = NODES.get(path);
        if (node == null) {
            throw new IllegalStateException("unregistered diagnostic storage");
        }
        return new IoSpan(node, entries.getFirst().getId().getIndex(),
                entries.getLast().getId().getIndex(), entries.size(), System.nanoTime());
    }

    public static void ack(Object header, AppendEntriesResponse response, Object replicator)
            throws ReflectiveOperationException {
        if (!enabled() || response == null || !response.getSuccess()) {
            return;
        }
        int count = (int) field(header, "entriesCount");
        if (count > 0) {
            long first = (long) field(header, "prevLogIndex") + 1;
            var options = (com.alipay.sofa.jraft.option.ReplicatorOptions) field(replicator, "options");
            point("ACK", options.getServerId().toString(), first, first + count - 1);
        }
    }

    private static String storageNode(Object storage) throws ReflectiveOperationException {
        String node = NODES.get((String) field(storage, "path"));
        if (node == null) {
            throw new IllegalStateException("unregistered diagnostic storage");
        }
        return node;
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    /**
     * Decodes only the fixed account command identity for diagnostic correlation.
     */
    public static long request(ByteBuffer source) {
        if (source == null || source.remaining() < 13) {
            return 0;
        }
        ByteBuffer bytes = source.duplicate();
        return bytes.getInt() == 1 && bytes.get() == 1 ? bytes.getLong() : 0;
    }

    /**
     * One synchronous native storage invocation, including its internal lock wait.
     */
    public record IoSpan(String node, long first, long last, int entries, long start) {
        public void finish(int written, Throwable failure) {
            emit(failure == null && written == entries ? "IO" : "IO_FAILED",
                    node, 0, first, last, start, System.nanoTime());
        }
    }

    @Name("io.hyperraft.AccountStage")
    public static final class StageEvent extends Event {
        public String stage;
        public String node;
        public long requestId;
        public long firstIndex;
        public long lastIndex;
        public long startNanos;
        public long endNanos;
        public int admissionSchema;
        public long batchDrainedNanos;
    }
}

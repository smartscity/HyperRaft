package diagnostic;

import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Opt-in, bounded, process-local diagnostic spans. No production dependency.
 * Writes only after the workload exits; timestamps share one JVM nanoTime clock.
 */
public final class Trace {
    private static final int LIMIT = 1_000_000;
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final AtomicLong REQUESTS = new AtomicLong();
    private static final AtomicLong DROPPED = new AtomicLong();
    private static final ConcurrentLinkedQueue<List<Span>> BUFFERS = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<List<Span>> BUFFER = ThreadLocal.withInitial(() -> {
        List<Span> buffer = new ArrayList<>();
        BUFFERS.add(buffer);
        return buffer;
    });
    private static final ThreadLocal<ArrayDeque<Span>> STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Boolean> GUARD = ThreadLocal.withInitial(() -> false);
    private static volatile boolean stopped;
    private static String output;

    public static void start(String filename) {
        output = filename;
        Runtime.getRuntime().addShutdownHook(new Thread(Trace::dump, "diagnostic-dump"));
    }

    public static Object enter(String method, Object self, Object[] args) {
        if (stopped || GUARD.get()) return null;
        // Polling methods are intentionally excluded by Agent's whitelist.
        long id = SEQUENCE.incrementAndGet();
        if (id > LIMIT) {
            DROPPED.incrementAndGet();
            return null;
        }
        GUARD.set(true);
        try {
            Span parent = STACK.get().peek();
            boolean client = method.endsWith("ClientWrites.execute")
                    || method.endsWith("JraftBenchmarkClient.execute");
            long request = client ? REQUESTS.incrementAndGet() : parent == null ? 0 : parent.request;
            Span span = new Span(id, parent == null ? 0 : parent.id, method, request);
            span.data = describe(self, 0) + " args=" + describe(args, 0);
            STACK.get().push(span);
            BUFFER.get().add(span);
            span.start = System.nanoTime();
            return span;
        } finally {
            GUARD.set(false);
        }
    }

    public static void exit(Object token, Object returned, Throwable failure) {
        if (!(token instanceof Span span)) return;
        long end = System.nanoTime();
        GUARD.set(true);
        try {
            span.end = end;
            if (span.method.endsWith("CounterCodec.encode") && returned instanceof byte[] payload
                    && payload.length >= 28 && span.request > 0) {
                // Preserve length and counter semantics; only unused padding changes.
                ByteBuffer.wrap(payload).putInt(12, 0x48525452).putLong(16, span.request);
            }
            span.result = failure == null ? describe(returned, 0) : "ERROR:" + failure.getClass().getName();
            if ((span.method.endsWith("ClientWrites.execute")
                    || span.method.endsWith("JraftBenchmarkClient.execute"))
                    && returned instanceof CompletionStage<?> future) {
                future.whenComplete((value, error) -> completion(span, value, error));
            }
            ArrayDeque<Span> stack = STACK.get();
            if (stack.peek() == span) stack.pop();
        } finally {
            GUARD.set(false);
        }
    }

    private static void completion(Span original, Object result, Throwable failure) {
        long end = System.nanoTime();
        long id = SEQUENCE.incrementAndGet();
        if (id > LIMIT || stopped) return;
        Span span = new Span(id, original.id, "CLIENT_TOTAL", original.request);
        span.start = original.start;
        span.end = end;
        span.data = original.data;
        span.result = failure == null ? String.valueOf(result) : "ERROR:" + failure.getClass().getName();
        BUFFER.get().add(span);
    }

    private static Object field(Object object, String name) {
        if (object == null) return null;
        for (Class<?> type = object.getClass(); type != null; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            } catch (ReflectiveOperationException | RuntimeException ignored) { }
        }
        return null;
    }

    private static Object call(Object object, String name) {
        if (object == null) return null;
        try {
            Method method = object.getClass().getMethod(name);
            method.setAccessible(true);
            return method.invoke(object);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            try {
                Method method = object.getClass().getDeclaredMethod(name);
                method.setAccessible(true);
                return method.invoke(object);
            } catch (ReflectiveOperationException | RuntimeException unavailable) {
                return null;
            }
        }
    }

    private static String payload(ByteBuffer bytes) {
        int position = bytes.position();
        if (bytes.remaining() >= 28 && bytes.getInt(position) == 1
                && bytes.getInt(position + 12) == 0x48525452) {
            return "bytes=" + bytes.remaining() + ";request=" + bytes.getLong(position + 16);
        }
        return "bytes=" + bytes.remaining();
    }

    private static String describe(Object value, int depth) {
        if (value == null) return "null";
        if (depth > 4) return value.getClass().getSimpleName();
        if (value instanceof Number || value instanceof Boolean || value instanceof String
                || value instanceof Enum<?> || value instanceof Path) return value.toString();
        if (value instanceof byte[] bytes) return payload(ByteBuffer.wrap(bytes));
        if (value instanceof ByteBuffer bytes) return payload(bytes.duplicate());
        if (value instanceof Object[] array) {
            StringBuilder text = new StringBuilder("[");
            for (int i = 0; i < Math.min(array.length, 64); i++) {
                if (i > 0) text.append('|');
                text.append(describe(array[i], depth + 1));
            }
            return text.append(']').toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder text = new StringBuilder("count=" + list.size() + "[");
            for (int i = 0; i < Math.min(list.size(), 32); i++) {
                if (i > 0) text.append('|');
                text.append(describe(list.get(i), depth + 1));
            }
            return text.append(']').toString();
        }
        String name = value.getClass().getName();
        String simple = value.getClass().getSimpleName();
        String identity = simple + "@" + Integer.toHexString(System.identityHashCode(value));
        if (simple.equals("LogEntry")) {
            if (name.startsWith("io.hyperraft")) return "entry=" + call(value, "index")
                    + ";term=" + call(value, "term") + ";" + describe(call(value, "payload"), depth + 1);
            return "entry=" + call(call(value, "getId"), "getIndex") + ";term="
                    + call(call(value, "getId"), "getTerm") + ";" + describe(call(value, "getData"), depth + 1);
        }
        if (simple.equals("Task")) return identity + ";" + describe(call(value, "getData"), depth + 1)
                + ";done=" + describe(call(value, "getDone"), depth + 1);
        if (simple.equals("Append")) return identity + ";" + describe(call(value, "payload"), depth + 1);
        if (simple.equals("WriteRequest")) return "rpc=" + call(value, "requestId") + ";group="
                + call(value, "groupId") + ";" + describe(call(value, "commandPayload"), depth + 1);
        if (simple.equals("WriteResponse")) return "rpc=" + call(value, "requestId") + ";status=" + call(value, "status");
        if (simple.equals("PeerRequest")) return "peer=" + call(value, "source") + ";rpc=" + call(value, "id")
                + ";" + describe(call(value, "payload"), depth + 1);
        if (simple.equals("Replication")) return "term=" + call(value, "term") + ";leader=" + call(value, "leaderId")
                + ";prev=" + call(value, "prevLogIndex") + ";commit=" + call(value, "leaderCommit")
                + ";" + describe(call(value, "entries"), depth + 1);
        if (simple.equals("ReplicationResult")) return value.toString();
        if (simple.equals("PeerMessage")) return "type=" + call(value, "type") + ";rpc=" + call(value, "requestId")
                + ";source=" + call(value, "sourceNodeId") + ";group=" + call(value, "groupId");
        if (simple.equals("AppendEntriesRequest")) return "peer=" + call(value, "getPeerId")
                + ";server=" + call(value, "getServerId") + ";prev=" + call(value, "getPrevLogIndex")
                + ";count=" + call(value, "getEntriesCount") + ";commit=" + call(value, "getCommittedIndex");
        if (simple.equals("AppendEntriesResponse")) return "success=" + call(value, "getSuccess")
                + ";last=" + call(value, "getLastLogIndex");
        if (simple.equals("WriteOptions")) return "sync=" + call(value, "sync") + ";disableWAL=" + call(value, "disableWAL");
        if (simple.equals("WriteBatch")) return "writeBatchCount=" + call(value, "count");
        if (simple.equals("NodeId") || simple.equals("GroupId") || simple.equals("PeerId")
                || simple.equals("LogId")) return value.toString();
        for (String key : new String[] {"path", "directory", "root", "nodeId", "topology", "request", "entry"}) {
            Object member = field(value, key);
            if (member != null) return identity + ";" + key + "=" + describe(member, depth + 1);
        }
        return identity;
    }

    private static String json(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }

    private static void dump() {
        stopped = true;
        GUARD.set(true);
        try (PrintWriter writer = new PrintWriter(output)) {
            writer.println("{\"type\":\"metadata\",\"clock\":\"single JVM System.nanoTime\",\"dropped\":"
                    + DROPPED.get() + ",\"limit\":" + LIMIT + "}");
            for (List<Span> buffer : BUFFERS) {
                for (Span span : buffer) {
                    writer.println("{\"id\":" + span.id + ",\"parent\":" + span.parent
                            + ",\"method\":" + json(span.method) + ",\"request\":" + span.request
                            + ",\"thread\":" + json(span.thread) + ",\"start\":" + span.start
                            + ",\"end\":" + span.end + ",\"data\":" + json(span.data)
                            + ",\"result\":" + json(span.result) + "}");
                }
            }
        } catch (Exception failure) {
            System.err.println("Diagnostic dump failed: " + failure);
        }
    }

    private static final class Span {
        final long id;
        final long parent;
        final String method;
        final long request;
        final String thread = Thread.currentThread().getName();
        long start;
        long end;
        String data = "";
        String result = "";

        Span(long id, long parent, String method, long request) {
            this.id = id;
            this.parent = parent;
            this.method = method;
            this.request = request;
        }
    }
}

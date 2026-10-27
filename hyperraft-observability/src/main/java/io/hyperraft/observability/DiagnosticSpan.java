package io.hyperraft.observability;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Opt-in JFR operation spans; identities are trace fields, never metric labels.
 *
 * <p>The caller owns a span until completion. Disabled recording returns a shared
 * no-op. No payload, queue, executor or protocol state is retained. CPU duration
 * is reported only when start and completion execute on the same thread.
 */
public final class DiagnosticSpan implements AutoCloseable {
    private static final EventType TYPE = EventType.getEventType(SpanEvent.class);
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final DiagnosticSpan DISABLED = new DiagnosticSpan(null);
    private final SpanEvent event;
    private final long cpuStarted;
    private boolean closed;

    private DiagnosticSpan(SpanEvent event) {
        this.event = event;
        cpuStarted = event == null ? -1 : cpu();
    }

    public static boolean enabled() {
        return TYPE.isEnabled();
    }

    public static DiagnosticSpan start(String stage, String node, String group,
                                       long requestId, long index) {
        if (!enabled()) {
            return DISABLED;
        }
        var event = new SpanEvent();
        event.stage = stage;
        event.node = node;
        event.group = group;
        event.requestId = requestId;
        event.firstIndex = index;
        event.lastIndex = index;
        event.originThreadId = Thread.currentThread().threadId();
        event.originThread = Thread.currentThread().getName();
        var span = new DiagnosticSpan(event);
        event.startNanos = System.nanoTime();
        return span;
    }

    /**
     * Binds a pre-existing RPC identity during synchronous client submission.
     */
    public void bindRequest(long requestId) {
        if (event != null) {
            event.requestId = requestId;
        }
    }

    /**
     * Records an already measured physical operation without owning its I/O.
     */
    public static void completed(String stage, String node, String group, long durationNanos) {
        var span = start(stage, node, group, 0, 0);
        if (span.event != null) {
            span.event.endNanos = span.event.startNanos;
            span.event.startNanos -= durationNanos;
            span.event.externalDuration = true;
            span.event.cpuNanos = -1;
            span.closed = true;
            span.event.commit();
        }
    }

    @Override
    public void close() {
        if (event == null || closed) {
            return;
        }
        closed = true;
        event.endNanos = System.nanoTime();
        long finished = cpu();
        event.cpuNanos = !event.externalDuration && cpuStarted >= 0 && finished >= cpuStarted
                && event.originThreadId == Thread.currentThread().threadId()
                ? finished - cpuStarted : -1;
        event.commit();
    }

    private static long cpu() {
        return THREADS.isCurrentThreadCpuTimeSupported() && THREADS.isThreadCpuTimeEnabled()
                ? THREADS.getCurrentThreadCpuTime() : -1;
    }

    @Name("io.hyperraft.DiagnosticSpan")
    @Category("HyperRaft")
    @Enabled(false)
    @StackTrace(false)
    static final class SpanEvent extends Event {
        public String stage;
        public String node;
        public String group;
        public long requestId;
        public long firstIndex;
        public long lastIndex;
        public long startNanos;
        public long endNanos;
        public long cpuNanos;
        public long originThreadId;
        public String originThread;
        public boolean externalDuration;
    }
}

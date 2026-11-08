package io.hyperraft.benchmark.diagnostics;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Observes one synchronous method invocation without retaining its receiver.
 *
 * <p>Every record belongs to the invoking thread and the bounded recording.
 * Inclusive wall/CPU values may contain child invocations; offline reduction owns
 * nesting and must not sum parent and child costs. No protocol state is read.
 */
public final class AtomicWriteProbe {
    private static final EventType TYPE = EventType.getEventType(Sample.class);
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private AtomicWriteProbe() {
    }

    /**
     * Initializes observer metadata and the CPU clock before measured admission.
     */
    public static void initialize() {
        TYPE.getName();
        cpu();
    }

    private static long cpu() {
        return THREADS.isCurrentThreadCpuTimeSupported() && THREADS.isThreadCpuTimeEnabled()
                ? THREADS.getCurrentThreadCpuTime() : -1;
    }

    public static Sample begin(String method, String descriptor) {
        if (!TYPE.isEnabled()) {
            return null;
        }
        var sample = new Sample();
        sample.method = method;
        sample.descriptor = descriptor;
        sample.begin();
        sample.startNanos = System.nanoTime();
        sample.cpuStart = cpu();
        return sample;
    }

    public static void finish(Sample sample, Throwable failure) {
        if (sample == null) {
            return;
        }
        long completedCpu = cpu();
        sample.endNanos = System.nanoTime();
        sample.cpuNanos = sample.cpuStart >= 0 && completedCpu >= sample.cpuStart
                ? completedCpu - sample.cpuStart : -1;
        sample.failed = failure != null;
        sample.end();
        sample.commit();
    }

    @Name("io.hyperraft.AtomicWriteProbe")
    @Enabled(false)
    @StackTrace(false)
    public static final class Sample extends Event {
        public String method;
        public String descriptor;
        public long startNanos;
        public long endNanos;
        public long cpuNanos;
        public boolean failed;
        private long cpuStart;
    }
}

package io.hyperraft.benchmark.diagnostics;

import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Records opt-in retrieval and Apply facts without retaining protocol objects.
 *
 * <p>One event belongs to one synchronous call. Advice suppresses observation
 * failures; these facts never authorize persistence, commit or completion.
 * Read bytes describe decoded segment record bytes, not physical device IOPS.
 */
public final class NormalWriteProbe {
    private static final EventType TYPE = EventType.getEventType(Sample.class);

    private NormalWriteProbe() {}

    /**
     * Begins one observation only while its explicit JFR event is enabled.
     */
    public static Sample begin(String stage, long first, long last, String group, String path) {
        if (!TYPE.isEnabled()) {
            return null;
        }
        Sample sample = new Sample();
        sample.stage = stage;
        sample.firstIndex = first;
        sample.lastIndex = last;
        sample.group = group;
        sample.path = path;
        sample.startNanos = System.nanoTime();
        return sample;
    }

    /**
     * Commits an observation after the owning call, including failed calls.
     */
    public static void finish(Sample sample, long count, long bytes, Throwable failure) {
        if (sample != null) {
            sample.endNanos = System.nanoTime();
            sample.count = count;
            sample.bytes = bytes;
            sample.failed = failure != null;
            sample.commit();
        }
    }

    /**
     * Scalar trace facts for offline per-thread interval correlation.
     */
    @Name("io.hyperraft.NormalWriteProbe")
    @Enabled(false)
    @StackTrace(false)
    public static final class Sample extends Event {
        public String stage;
        public String group;
        public String path;
        public long firstIndex;
        public long lastIndex;
        public long startNanos;
        public long endNanos;
        public long count;
        public long bytes;
        public long queueWaitNanos = -1;
        public boolean failed;
    }
}

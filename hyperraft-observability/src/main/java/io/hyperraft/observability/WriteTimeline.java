package io.hyperraft.observability;

import jdk.jfr.Category;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;

/**
 * Optional JFR event timeline for overlapping write stages.
 *
 * <p>Log positions correlate trace events only; they are never metric labels.
 * Events retain no payload or request identity. Disabled recording allocates no
 * event. Analyze timestamps as a dependency graph, not a sum of overlapping spans.
 */
public final class WriteTimeline {
    public enum Stage {
        RESERVED, SUBMITTED, IO_BEGIN, DURABLE, SENT, FOLLOWER_RECEIVED, ACK_SENT, ACK,
        COMMIT_SUBMITTED, COMMIT_IO_BEGIN, COMMIT_DURABLE, COMMITTED, APPLIED, RESPONSE, PREPARED
    }

    private static final EventType TYPE = EventType.getEventType(WriteStageEvent.class);

    private WriteTimeline() {}

    public static boolean enabled() {
        return TYPE.isEnabled();
    }

    public static void record(String node, String group, Stage stage, long first,
                              long last, int requests, long bytes, long durationNanos) {
        if (!TYPE.isEnabled()) {
            return;
        }
        var event = new WriteStageEvent();
        event.node = node;
        event.group = group;
        event.stage = stage.name();
        event.firstIndex = first;
        event.lastIndex = last;
        event.requests = requests;
        event.bytes = bytes;
        event.durationNanos = durationNanos;
        event.atNanos = System.nanoTime();
        event.commit();
    }

    @Name("io.hyperraft.WriteStage")
    @Label("Write stage")
    @Category("HyperRaft")
    static final class WriteStageEvent extends Event {
        public String node;
        public String group;
        public String stage;
        public long firstIndex;
        public long lastIndex;
        public int requests;
        public long bytes;
        public long durationNanos;
        public long atNanos;
    }
}

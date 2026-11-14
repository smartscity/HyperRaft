package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.transport.peer.PeerMessage;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Correlates outbound queue admission, encoding and actual Aeron publication.
 *
 * <p>This opt-in observer owns bounded scalar frame identities only. Reflection
 * adapts old materialized messages and new immutable encoding plans without
 * linking a common harness to new production APIs. Protocol values are read,
 * never changed; failures emit invalidating evidence. Retained frame keys are
 * removed on their existing close lifecycle and never outlive accepted work.
 */
public final class OutboundPublicationProbe {
    private static final EventType TYPE = EventType.getEventType(Sample.class);
    private static final int MAX_FRAMES = 65_536;
    private static final AtomicLong SEQUENCE = new AtomicLong();
    private static final Map<Object, Frame> FRAMES = new IdentityHashMap<>();
    private static final ThreadLocal<Admission> ADMISSION = new ThreadLocal<>();
    private static final ThreadLocal<Attempt> ATTEMPT = new ThreadLocal<>();
    private static final ClassValue<Map<String, Field>> FIELDS = new ClassValue<>() {
        @Override
        protected Map<String, Field> computeValue(Class<?> type) {
            Map<String, Field> result = new HashMap<>();
            for (Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                result.put(field.getName(), field);
            }
            return result;
        }
    };

    private OutboundPublicationProbe() {
    }

    /**
     * Registers the event before a recording enables it.
     */
    public static void initialize() {
    }

    /**
     * Opens one existing synchronized outbound admission call.
     */
    public static Admission admission(Object target) {
        if (!TYPE.isEnabled()) {
            return null;
        }
        Admission previous = ADMISSION.get();
        Admission current = new Admission(previous, String.valueOf(target), System.nanoTime());
        ADMISSION.set(current);
        return current;
    }

    /**
     * Assigns an immutable identity to a replication frame after construction.
     */
    public static void frame(Object owner, Object encoding) {
        Admission admission = ADMISSION.get();
        if (admission == null) {
            return;
        }
        try {
            Frame frame = identify(encoding, admission.target);
            if (frame == null) {
                return;
            }
            synchronized (FRAMES) {
                if (FRAMES.size() >= MAX_FRAMES || FRAMES.putIfAbsent(owner, frame) != null) {
                    throw new IllegalStateException("outbound observation bound or duplicate frame");
                }
            }
            admission.owner = owner;
            admission.frame = frame;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            invalid();
        }
    }

    /**
     * Marks completed admission while its original monitor still excludes drain.
     */
    public static void admitted(Admission admission, Throwable failure) {
        if (admission == null) {
            return;
        }
        try {
            if (admission.frame != null) {
                Sample sample = sample(admission.frame, "ADMITTED", 0);
                sample.startNanos = admission.startNanos;
                finish(sample, failure);
                if (failure != null) {
                    synchronized (FRAMES) {
                        FRAMES.remove(admission.owner);
                    }
                }
            }
        } finally {
            if (admission.previous == null) {
                ADMISSION.remove();
            } else {
                ADMISSION.set(admission.previous);
            }
        }
    }

    /**
     * Opens one bounded publication attempt without changing retry behavior.
     */
    public static Attempt attempt(Object owner) {
        if (!TYPE.isEnabled()) {
            return null;
        }
        Frame frame;
        synchronized (FRAMES) {
            frame = FRAMES.get(owner);
        }
        if (frame == null) {
            return null;
        }
        try {
            Attempt attempt = new Attempt(ATTEMPT.get(), frame, ++frame.attempts,
                    field(owner, "lease") != null);
            ATTEMPT.set(attempt);
            return attempt;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            invalid();
            return null;
        }
    }

    /**
     * Records the original return, including nonpositive backpressure results.
     */
    public static void attempted(Attempt attempt, long position, Throwable failure) {
        if (attempt == null) {
            return;
        }
        try {
            Sample sample = sample(attempt.frame, "ATTEMPT", attempt.number);
            sample.startNanos = attempt.startNanos;
            sample.position = position;
            sample.retainedLease = attempt.retainedLease;
            finish(sample, failure);
        } finally {
            if (attempt.previous == null) {
                ATTEMPT.remove();
            } else {
                ATTEMPT.set(attempt.previous);
            }
        }
    }

    /**
     * Observes outer frame encoding inside its actual publication attempt.
     */
    public static Sample encoding() {
        Attempt attempt = ATTEMPT.get();
        return attempt == null ? null : sample(attempt.frame, "ENCODING", attempt.number);
    }

    /**
     * Marks claim commit/abort or positive offer only after the call returns.
     */
    public static void point(String stage) {
        Attempt attempt = ATTEMPT.get();
        if (attempt != null) {
            finish(sample(attempt.frame, stage, attempt.number), null);
        }
    }

    /**
     * Closes observer retention at the existing frame resource lifecycle.
     */
    public static void closed(Object owner, Throwable failure) {
        Frame frame;
        synchronized (FRAMES) {
            frame = FRAMES.remove(owner);
        }
        if (frame != null) {
            finish(sample(frame, "FRAME_CLOSED", frame.attempts), failure);
        }
    }

    /**
     * Emits a monotonic interval and its original failure state.
     */
    public static void finish(Sample sample, Throwable failure) {
        if (sample != null) {
            sample.endNanos = System.nanoTime();
            sample.failed = failure != null;
            sample.commit();
        }
    }

    private static Frame identify(Object encoding, String target) throws ReflectiveOperationException {
        Object header;
        PeerMessage message = null;
        if (FIELDS.get(encoding.getClass()).containsKey("header")) {
            header = field(encoding, "header");
        } else {
            message = (PeerMessage) field(encoding, "message");
            header = message;
        }
        Object type = header.getClass().getMethod("type").invoke(header);
        if (!type.toString().equals("REPLICATION")) {
            return null;
        }
        long requestId = (long) header.getClass().getMethod("requestId").invoke(header);
        String node = identity(header, "sourceNodeId");
        String group = identity(header, "groupId");
        String cluster = identity(header, "clusterId");
        Replication replication = null;
        if (message == null) {
            Object payload = field(encoding, "payload");
            if (FIELDS.get(payload.getClass()).containsKey("replication")) {
                replication = (Replication) field(payload, "replication");
            } else {
                message = (PeerMessage) field(payload, "message");
            }
        }
        long term;
        long previous;
        int entries;
        if (replication != null) {
            term = replication.term();
            previous = replication.prevLogIndex();
            entries = replication.entries().size();
        } else {
            // Read the immutable owned bytes directly; payload() would clone them.
            ByteBuffer payload = ByteBuffer.wrap((byte[]) field(message, "payload")).asReadOnlyBuffer();
            int version = Byte.toUnsignedInt(payload.get());
            if (version != 3) {
                throw new IllegalArgumentException("unsupported observed replication version");
            }
            term = payload.getLong();
            previous = payload.getLong();
            payload.getLong();
            payload.getLong();
            int leaderBytes = payload.getInt();
            if (leaderBytes < 0 || leaderBytes > payload.remaining() - Integer.BYTES) {
                throw new IllegalArgumentException("invalid observed leader identity length");
            }
            payload.position(payload.position() + leaderBytes);
            entries = payload.getInt();
        }
        if (term < 0 || previous < 0 || entries < 0 || entries > 4096) {
            throw new IllegalArgumentException("invalid observed replication identity");
        }
        return new Frame(SEQUENCE.incrementAndGet(), cluster, group, node, target,
                requestId, term, previous + 1, previous + entries);
    }

    private static String identity(Object header, String accessor) throws ReflectiveOperationException {
        Object value = header.getClass().getMethod(accessor).invoke(header);
        return (String) value.getClass().getMethod("value").invoke(value);
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = FIELDS.get(owner.getClass()).get(name);
        if (field == null) {
            throw new NoSuchFieldException(name);
        }
        return field.get(owner);
    }

    private static Sample sample(Frame frame, String stage, long attempt) {
        Sample sample = new Sample();
        sample.stage = stage;
        sample.frameId = frame.id;
        sample.cluster = frame.cluster;
        sample.group = frame.group;
        sample.node = frame.node;
        sample.target = frame.target;
        sample.requestId = frame.requestId;
        sample.term = frame.term;
        sample.firstIndex = frame.firstIndex;
        sample.lastIndex = frame.lastIndex;
        sample.attempt = attempt;
        sample.startNanos = System.nanoTime();
        return sample;
    }

    private static void invalid() {
        Sample sample = new Sample();
        sample.stage = "OBSERVATION_FAILED";
        sample.startNanos = System.nanoTime();
        finish(sample, new IllegalStateException("outbound observation failed"));
    }

    /**
     * Holds one admission observer scope, not protocol state.
     */
    public static final class Admission {
        private final Admission previous;
        private final String target;
        private final long startNanos;
        private Object owner;
        private Frame frame;

        private Admission(Admission previous, String target, long startNanos) {
            this.previous = previous;
            this.target = target;
            this.startNanos = startNanos;
        }
    }

    /**
     * Holds one send attempt on its existing outbound owner thread.
     */
    public static final class Attempt {
        private final Attempt previous;
        private final Frame frame;
        private final long number;
        private final boolean retainedLease;
        private final long startNanos = System.nanoTime();

        private Attempt(Attempt previous, Frame frame, long number, boolean retainedLease) {
            this.previous = previous;
            this.frame = frame;
            this.number = number;
            this.retainedLease = retainedLease;
        }
    }

    private static final class Frame {
        private final long id;
        private final String cluster;
        private final String group;
        private final String node;
        private final String target;
        private final long requestId;
        private final long term;
        private final long firstIndex;
        private final long lastIndex;
        private long attempts;

        private Frame(long id, String cluster, String group, String node, String target,
                long requestId, long term, long firstIndex, long lastIndex) {
            this.id = id;
            this.cluster = cluster;
            this.group = group;
            this.node = node;
            this.target = target;
            this.requestId = requestId;
            this.term = term;
            this.firstIndex = firstIndex;
            this.lastIndex = lastIndex;
        }
    }

    /**
     * One scalar event; a positive claim reservation alone is never publication.
     */
    @Name("io.hyperraft.OutboundPublication")
    @Enabled(false)
    @StackTrace(false)
    public static final class Sample extends Event {
        public int schemaVersion = 1;
        public String stage;
        public String cluster = "";
        public String group = "";
        public String node = "";
        public String target = "";
        public long frameId;
        public long requestId;
        public long term;
        public long firstIndex;
        public long lastIndex;
        public long attempt;
        public long startNanos;
        public long endNanos;
        public long position;
        public boolean retainedLease;
        public boolean failed;
    }
}

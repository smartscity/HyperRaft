package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.replication.leader.ReplicationProgress;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Observes owner-thread peer gates without retaining protocol objects or payloads.
 *
 * <p>ClassValue retains reflection metadata for the fixed set of instrumented
 * runtime value types. JFR owns bounded recording retention. Access failures
 * become explicit invalidating events, never fabricated idle-window evidence.
 */
public final class PeerReplicationProbe {
    private static final EventType TYPE = EventType.getEventType(Sample.class);
    private static final ClassValue<Map<String, Field>> FIELDS = new ClassValue<>() {
        @Override
        protected Map<String, Field> computeValue(Class<?> type) {
            Map<String, Field> fields = new HashMap<>();
            for (Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                fields.put(field.getName(), field);
            }
            return Map.copyOf(fields);
        }
    };

    private PeerReplicationProbe() {}

    /**
     * Captures each effective peer after the immutable append plan is prepared.
     */
    public static void prepared(Object session, Object plan, List<LogEntry> entries) {
        if (!TYPE.isEnabled()) {
            return;
        }
        try {
            Map<?, ?> progress = (Map<?, ?>) field(session, "snapshot");
            boolean windowed = FIELDS.get(session.getClass()).containsKey("windows");
            Map<?, ?> inflight = (Map<?, ?>) field(session, windowed ? "windows" : "inflight");
            List<?> offers = (List<?>) field(plan, "offers");
            for (var value : progress.entrySet()) {
                NodeId peer = (NodeId) value.getKey();
                ReplicationProgress position = (ReplicationProgress) value.getValue();
                Sample sample = sample("PREPARE", peer);
                sample.term = (long) field(plan, "term");
                sample.firstIndex = entries.getFirst().index();
                sample.lastIndex = entries.getLast().index();
                sample.bytes = bytes(entries);
                sample.confirmedNextIndex = position.nextIndex();
                sample.nextIndex = position.nextIndex();
                if (FIELDS.get(session.getClass()).containsKey("durableAcks")) {
                    Map<?, ?> claims = (Map<?, ?>) field(field(session, "durableAcks"), "claims");
                    Object claim = claims.get(peer);
                    if (claim != null && FIELDS.get(claim.getClass()).containsKey("promoted")) {
                        sample.nextIndex = Math.max(sample.nextIndex, (long) field(claim, "index") + 1);
                    }
                }
                sample.matchIndex = position.matchIndex();
                Object retained = inflight.get(peer);
                if (windowed && retained != null) {
                    Map<?, ?> flights = (Map<?, ?>) field(retained, "requests");
                    sample.pendingCount = flights.size();
                    for (Object flight : flights.values()) {
                        Replication request = (Replication) field(flight, "replication");
                        sample.windowBytes += bytes(request.entries());
                        sample.nextIndex = Math.max(sample.nextIndex,
                                request.prevLogIndex() + request.entries().size() + 1);
                    }
                    retained = flights.isEmpty() ? null : flights.values().iterator().next();
                }
                pending(sample, retained);
                for (Object offer : offers) {
                    if (peer.equals(field(offer, "peer"))) {
                        Replication request = (Replication) field(offer, "request");
                        sample.offeredFirst = request.prevLogIndex() + 1;
                        sample.offeredLast = request.prevLogIndex() + request.entries().size();
                        sample.offered = sample.offeredFirst <= sample.firstIndex
                                && sample.offeredLast >= sample.lastIndex;
                        break;
                    }
                }
                sample.commit();
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            failed("PREPARE", failure);
        }
    }

    /**
     * Records the immutable request installed in a peer's single-flight slot.
     */
    public static void tracked(NodeId peer, long id, Replication request) {
        if (!TYPE.isEnabled()) {
            return;
        }
        Sample sample = sample("TRACK", peer);
        sample.requestId = id;
        request(sample, request);
        sample.commit();
    }

    /**
     * Records the incoming identity and the actual acknowledgement decision.
     */
    public static void acknowledged(Object reply, long term, Object decision) {
        if (!TYPE.isEnabled()) {
            return;
        }
        try {
            Sample sample = sample("ACK", (NodeId) field(reply, "source"));
            sample.requestId = (long) field(reply, "id");
            sample.term = term;
            sample.status = decision.toString();
            sample.ackMatch = ((io.hyperraft.core.protocol.ReplicationResult) field(reply, "payload")).matchIndex();
            sample.commit();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            failed("ACK", failure);
        }
    }

    /**
     * Separates retransmission of an existing identity from new tracked work.
     */
    public static void retried(NodeId peer, Object retained) {
        if (!TYPE.isEnabled() || retained == null) {
            return;
        }
        try {
            Sample sample = sample("RETRY", peer);
            sample.requestId = (long) field(retained, "id");
            request(sample, (Replication) field(retained, "replication"));
            sample.commit();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            failed("RETRY", failure);
        }
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = FIELDS.get(owner.getClass()).get(name);
        if (field == null) {
            throw new NoSuchFieldException(name);
        }
        return field.get(owner);
    }

    private static Sample sample(String stage, NodeId peer) {
        Sample sample = new Sample();
        sample.stage = stage;
        sample.peer = peer.value();
        sample.atNanos = System.nanoTime();
        return sample;
    }

    private static void request(Sample sample, Replication request) {
        sample.term = request.term();
        sample.firstIndex = request.prevLogIndex() + 1;
        sample.lastIndex = request.prevLogIndex() + request.entries().size();
        sample.bytes = bytes(request.entries());
    }

    private static void pending(Sample sample, Object retained) throws ReflectiveOperationException {
        if (retained != null) {
            Replication request = (Replication) field(retained, "replication");
            sample.pendingId = (long) field(retained, "id");
            sample.pendingFirst = request.prevLogIndex() + 1;
            sample.pendingLast = request.prevLogIndex() + request.entries().size();
            sample.pendingBytes = bytes(request.entries());
        }
    }

    private static long bytes(List<LogEntry> entries) {
        long bytes = 0;
        for (LogEntry entry : entries) {
            bytes += entry.payloadLength();
        }
        return bytes;
    }

    private static void failed(String stage, Throwable failure) {
        Sample sample = new Sample();
        sample.stage = "PROBE_FAILED";
        sample.status = stage + ":" + failure.getClass().getName();
        sample.atNanos = System.nanoTime();
        sample.commit();
    }

    /**
     * Scalar facts for offline single-Group owner and per-peer correlation.
     */
    @Name("io.hyperraft.PeerReplicationProbe")
    @Enabled(false)
    @StackTrace(false)
    public static final class Sample extends Event {
        public long ackMatch;
        public int pendingCount;
        public long windowBytes;
        public String stage;
        public String peer;
        public String status;
        public long atNanos;
        public long term;
        public long requestId;
        public long firstIndex;
        public long lastIndex;
        public long bytes;
        public long nextIndex;
        public long confirmedNextIndex;
        public long offeredFirst;
        public long offeredLast;
        public long matchIndex;
        public long pendingId;
        public long pendingFirst;
        public long pendingLast;
        public long pendingBytes;
        public boolean offered;
    }
}

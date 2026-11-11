package io.hyperraft.benchmark.diagnostics;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.replication.leader.ReplicationProgress;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Owns scalar, opt-in send-path observations, never protocol state.
 *
 * <p>Window fields are read only on their protocol owner. Events retain no
 * requests or payloads; the recording owns bounded retention. Reflection failure
 * emits a failed observation so offline validation cannot invent idle time.
 */
public final class SendPathProbe {
    private static final EventType TYPE = EventType.getEventType(Sample.class);
    private static final ClassValue<Map<String, Field>> FIELDS = new ClassValue<>() {
        @Override
        protected Map<String, Field> computeValue(Class<?> type) {
            Map<String, Field> fields = new HashMap<>();
            for (Field field : type.getDeclaredFields()) {
                field.setAccessible(true);
                fields.put(field.getName(), field);
            }
            return fields;
        }
    };

    private SendPathProbe() {}

    /**
     * Starts a synchronous observation without retaining its target object.
     */
    public static Sample begin(String stage) {
        if (!TYPE.isEnabled()) {
            return null;
        }
        Sample sample = new Sample();
        sample.stage = stage;
        sample.startNanos = System.nanoTime();
        return sample;
    }

    /**
     * Finishes even failed calls; observation errors never authorize progress.
     */
    public static void finish(Sample sample, Throwable failure) {
        if (sample != null) {
            sample.endNanos = System.nanoTime();
            sample.failed = failure != null;
            sample.commit();
        }
    }

    /**
     * Captures a bounded owner-only snapshot of each effective peer window.
     */
    public static void windows(Object session) {
        if (!TYPE.isEnabled()) {
            return;
        }
        try {
            Map<?, ?> progress = (Map<?, ?>) field(session, "snapshot");
            Map<?, ?> windows = (Map<?, ?>) field(session, "windows");
            Map<?, ?> claims = (Map<?, ?>) field(field(session, "durableAcks"), "claims");
            ReplicationWindowSettings limits = (ReplicationWindowSettings) field(session, "windowSettings");
            for (var entry : progress.entrySet()) {
                Sample sample = begin("WINDOW");
                sample.peer = ((NodeId) entry.getKey()).value();
                sample.nextIndex = ((ReplicationProgress) entry.getValue()).nextIndex();
                Object claim = claims.get(entry.getKey());
                boolean independentRemotePrefix = claim != null
                        && FIELDS.get(claim.getClass()).containsKey("promoted");
                sample.remotePending = claim != null;
                sample.deferred = claim != null && !independentRemotePrefix;
                if (independentRemotePrefix) {
                    sample.remoteAckIndex = (long) field(claim, "index");
                    sample.nextIndex = Math.max(sample.nextIndex, sample.remoteAckIndex + 1);
                }
                sample.limitRequests = limits.maxRequests();
                sample.limitBytes = limits.maxBytes();
                Object window = windows.get(entry.getKey());
                boolean probeOnly = false;
                if (window != null) {
                    Map<?, ?> requests = (Map<?, ?>) field(window, "requests");
                    sample.count = requests.size();
                    sample.bytes = (long) field(window, "bytes");
                    for (Object retained : requests.values()) {
                        Replication request = (Replication) field(retained, "replication");
                        sample.nextIndex = Math.max(sample.nextIndex,
                                request.prevLogIndex() + request.entries().size() + 1);
                        probeOnly = requests.size() == 1 && request.entries().isEmpty();
                    }
                }
                sample.allowed = !sample.deferred && (probeOnly || sample.count < sample.limitRequests
                        && sample.bytes + 48L * 1024 <= sample.limitBytes);
                finish(sample, null);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            finish(begin("PROBE_FAILED"), failure);
        }
    }

    /**
     * Records both queue membership and window state at a pump entry.
     */
    public static void pump(Object flow) {
        if (!TYPE.isEnabled()) {
            return;
        }
        try {
            Object session = field(flow, "session");
            windows(session);
            var queued = (java.util.Set<?>) field(field(flow, "queuedPeers"), "pending");
            for (Object peer : ((Map<?, ?>) field(session, "snapshot")).keySet()) {
                point("QUEUE_STATE", (NodeId) peer, queued.contains(peer));
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            finish(begin("PROBE_FAILED"), failure);
        }
    }

    /**
     * Records a peer-specific actual observation rather than invoking a gate.
     */
    public static void point(String stage, NodeId peer, boolean value) {
        Sample sample = begin(stage);
        if (sample != null && peer != null) {
            sample.peer = peer.value();
            sample.allowed = value;
            finish(sample, null);
        }
    }

    /**
     * Associates a channel publication with immutable peer and log identities.
     */
    public static Sample publication(NodeId peer, long id, Replication request) {
        Sample sample = begin("H_PUBLICATION");
        if (sample != null) {
            sample.peer = peer.value();
            sample.requestId = id;
            sample.term = request.term();
            sample.firstIndex = request.prevLogIndex() + 1;
            sample.lastIndex = request.prevLogIndex() + request.entries().size();
        }
        return sample;
    }

    /**
     * Observes immutable acknowledgement identity across transport admission and
     * owner consumption, without decoding or retaining the message payload.
     */
    public static Sample acknowledgement(String stage, io.hyperraft.transport.peer.PeerMessage message) {
        if (message.type() != io.hyperraft.transport.peer.MessageType.REPLICATION_RESULT) {
            return null;
        }
        Sample sample = begin(stage);
        if (sample != null) {
            sample.peer = message.sourceNodeId().value();
            sample.requestId = message.requestId();
        }
        return sample;
    }

    /**
     * Tags pinned JRaft preparation with its actual peer, without fetching logs.
     */
    public static Sample jraftPreparation(Object replicator) {
        Sample sample = begin("J_PREPARATION");
        if (sample != null) {
            try {
                var options = (com.alipay.sofa.jraft.option.ReplicatorOptions) field(replicator, "options");
                sample.node = options.getServerId().toString();
                sample.peer = options.getPeerId().toString();
            } catch (ReflectiveOperationException | RuntimeException failure) {
                finish(sample, failure);
                return null;
            }
        }
        return sample;
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = FIELDS.get(owner.getClass()).get(name);
        if (field == null) {
            throw new NoSuchFieldException(name);
        }
        return field.get(owner);
    }

    /**
     * One bounded scalar event; timestamps are monotonic in the same JVM.
     */
    @Name("io.hyperraft.SendPathProbe")
    @Enabled(false)
    @StackTrace(false)
    public static final class Sample extends Event {
        public String stage;
        public String node = "";
        public String peer = "";
        public long startNanos;
        public long endNanos;
        public long firstIndex;
        public long lastIndex;
        public long term;
        public long requestId;
        public long nextIndex;
        public long count;
        public long bytes;
        public long limitRequests;
        public long limitBytes;
        public boolean deferred;
        public boolean remotePending;
        public long remoteAckIndex;
        public boolean allowed;
        public boolean failed;
    }
}

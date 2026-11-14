package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.diagnostics.OutboundPublicationProbe;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerHeader;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.file.Path;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;

class OutboundPublicationProbeTest {
    @Test
    void oldAndNewEncodingsRetainTheSameIdentityWithoutLinkingNewApisInObserver(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var request = new Replication(7, new NodeId("leader"), 12, 6, 11,
                List.of(new LogEntry(13, 7, new byte[] {1, 2})));
        var header = new PeerHeader(MessageType.REPLICATION, 21, new ClusterId("cluster"),
                new GroupId("group"), new NodeId("leader"));
        var legacy = new LegacyEncoding(new PeerMessage(header.type(), header.requestId(),
                header.clusterId(), header.groupId(), header.sourceNodeId(), RaftPeerCodec.encode(request)));
        var retained = PeerProtocolCodec.prepare(header, RaftPeerCodec.prepareReplication(request));
        var message = PeerProtocolCodec.prepare(legacy.message);
        OutboundPublicationProbe.initialize();
        assertNull(OutboundPublicationProbe.admission("disabled"));
        Path file = directory.resolve("publication.jfr");
        try (var recording = new Recording()) {
            recording.enable("io.hyperraft.OutboundPublication");
            recording.start();
            for (Object encoding : List.of(legacy, retained, message)) {
                Frame owner = new Frame();
                var admission = OutboundPublicationProbe.admission("peer:9010");
                OutboundPublicationProbe.frame(owner, encoding);
                OutboundPublicationProbe.admitted(admission, null);
                var attempt = OutboundPublicationProbe.attempt(owner);
                assertNotNull(attempt);
                var span = OutboundPublicationProbe.encoding();
                OutboundPublicationProbe.finish(span, null);
                OutboundPublicationProbe.point("CLAIM_COMMIT");
                OutboundPublicationProbe.attempted(attempt, 42, null);
                OutboundPublicationProbe.closed(owner, null);
                assertNull(OutboundPublicationProbe.attempt(owner));
            }
            recording.stop();
            recording.dump(file);
        }
        List<RecordedEvent> events = read(file);
        assertEquals(15, events.size());
        assertEquals(3, events.stream().map(e -> e.getLong("frameId")).distinct().count());
        for (var event : events) {
            assertFalse(event.getBoolean("failed"));
            assertEquals("cluster", event.getString("cluster"));
            assertEquals("group", event.getString("group"));
            assertEquals("leader", event.getString("node"));
            assertEquals("peer:9010", event.getString("target"));
            assertEquals(21, event.getLong("requestId"));
            assertEquals(7, event.getLong("term"));
            assertEquals(13, event.getLong("firstIndex"));
            assertEquals(13, event.getLong("lastIndex"));
            assertTrue(event.getLong("endNanos") >= event.getLong("startNanos"));
        }
        assertNull(OutboundPublicationProbe.admission("disabled-again"));
    }

    @Test
    void backpressureAbortAndRetainedOfferAreDifferentAttempts(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var request = new Replication(1, new NodeId("leader"), 0, 0, 0, List.of());
        var message = new PeerMessage(MessageType.REPLICATION, 1, new ClusterId("cluster"),
                new GroupId("group"), new NodeId("leader"), RaftPeerCodec.encode(request));
        Frame owner = new Frame();
        Path file = directory.resolve("attempts.jfr");
        try (var recording = new Recording()) {
            recording.enable("io.hyperraft.OutboundPublication");
            recording.start();
            var admission = OutboundPublicationProbe.admission("peer");
            OutboundPublicationProbe.frame(owner, PeerProtocolCodec.prepare(message));
            OutboundPublicationProbe.admitted(admission, null);
            var backpressured = OutboundPublicationProbe.attempt(owner);
            OutboundPublicationProbe.attempted(backpressured, -2, null);
            var failed = OutboundPublicationProbe.attempt(owner);
            OutboundPublicationProbe.finish(OutboundPublicationProbe.encoding(), new IllegalStateException());
            OutboundPublicationProbe.point("CLAIM_ABORT");
            OutboundPublicationProbe.attempted(failed, 0, new IllegalStateException());
            owner.lease = new Object();
            var offered = OutboundPublicationProbe.attempt(owner);
            OutboundPublicationProbe.point("OFFER_ACCEPTED");
            OutboundPublicationProbe.attempted(offered, 99, null);
            OutboundPublicationProbe.closed(owner, null);
            recording.stop();
            recording.dump(file);
        }
        var events = read(file);
        var attempts = events.stream().filter(e -> e.getString("stage").equals("ATTEMPT")).toList();
        assertEquals(List.of(1L, 2L, 3L), attempts.stream().map(e -> e.getLong("attempt")).toList());
        assertEquals(-2, attempts.get(0).getLong("position"));
        assertTrue(attempts.get(1).getBoolean("failed"));
        assertTrue(attempts.get(2).getBoolean("retainedLease"));
        assertEquals(1, events.stream().filter(e -> e.getString("stage").equals("OFFER_ACCEPTED")).count());
        assertEquals(0, events.stream().filter(e -> e.getString("stage").equals("CLAIM_COMMIT")).count());
        assertEquals(1, events.stream().filter(e -> e.getString("stage").equals("CLAIM_ABORT")).count());
    }

    @Test
    void observationFailureIsExplicitAndDoesNotAuthorizePublication(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        Path file = directory.resolve("failure.jfr");
        try (var recording = new Recording()) {
            recording.enable("io.hyperraft.OutboundPublication");
            recording.start();
            var admission = OutboundPublicationProbe.admission("peer");
            OutboundPublicationProbe.frame(new Frame(), new Object());
            OutboundPublicationProbe.admitted(admission, null);
            recording.stop();
            recording.dump(file);
        }
        var events = read(file);
        assertEquals(1, events.size());
        assertEquals("OBSERVATION_FAILED", events.get(0).getString("stage"));
        assertTrue(events.get(0).getBoolean("failed"));
        assertEquals(0, events.get(0).getLong("frameId"));
    }

    private static List<RecordedEvent> read(Path path) throws Exception {
        return RecordingFile.readAllEvents(path).stream().filter(event ->
                event.getEventType().getName().equals("io.hyperraft.OutboundPublication")).toList();
    }

    private static final class Frame {
        private Object lease;
    }

    private static final class LegacyEncoding {
        private final PeerMessage message;

        private LegacyEncoding(PeerMessage message) {
            this.message = message;
        }
    }
}

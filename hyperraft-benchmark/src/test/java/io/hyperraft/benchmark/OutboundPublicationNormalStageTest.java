package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.peer.AeronPeerTransport;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerHeader;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.net.ServerSocket;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Proves the real JVM agent sees claim commits and fragmented positive offers.
 *
 * <p>Four finite messages cross a real Aeron driver and are byte-checked by the
 * receiver. This is a correctness prerequisite, never a timed workload result.
 */
@Timeout(45)
@EnabledIfSystemProperty(named = "benchmark.sendPathProbes", matches = "true")
class OutboundPublicationNormalStageTest {
    @Test
    void realAgentObservesBothPublicationPaths(@org.junit.jupiter.api.io.TempDir Path temporary)
            throws Exception {
        Path evidence = Path.of("build/normal-publication-fixtures");
        Files.createDirectories(evidence);
        Path recordingFile = evidence.resolve("stages.jfr");
        String directory = temporary.resolve("driver").toString();
        Endpoint destination = endpoint();
        ArrayBlockingQueue<PeerMessage> received = new ArrayBlockingQueue<>(4);
        var config = new AeronTransportConfig(directory, 12001, 8, 5000, false);
        try (var driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                     .aeronDirectoryName(directory).threadingMode(ThreadingMode.SHARED)
                     .dirDeleteOnShutdown(true));
             var workers = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                     "publication-proof", 2, 2, ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
             var receiver = new AeronPeerTransport(destination, config);
             var source = new AeronPeerTransport(endpoint(), config);
             var recording = new Recording()) {
            receiver.start(message -> {
                assertTrue(received.offer(message));
                return PeerAdmission.ACCEPTED;
            }, workers.executor());
            source.start(ignored -> PeerAdmission.ACCEPTED, workers.executor());
            recording.enable("io.hyperraft.OutboundPublication");
            recording.start();
            long id = 0;
            for (int size : new int[] {29, 8192}) {
                for (boolean retained : new boolean[] {false, true}) {
                    var replication = new Replication(1, new NodeId("source"), 0, 0, 0,
                            List.of(new LogEntry(1, 1, new byte[size])));
                    var header = new PeerHeader(MessageType.REPLICATION, ++id,
                            new ClusterId("proof"), new GroupId("group"), new NodeId("source"));
                    var message = new PeerMessage(header.type(), id, header.clusterId(),
                            header.groupId(), header.sourceNodeId(), RaftPeerCodec.encode(replication));
                    var completed = retained
                            ? source.sendEncoded(destination, PeerProtocolCodec.prepare(header,
                                    RaftPeerCodec.prepareReplication(replication)))
                            : source.send(destination, message);
                    completed.toCompletableFuture().get(6, TimeUnit.SECONDS);
                    var actual = received.poll(6, TimeUnit.SECONDS);
                    assertNotNull(actual);
                    assertArrayEquals(PeerProtocolCodec.encode(message), PeerProtocolCodec.encode(actual));
                }
            }
            recording.stop();
            recording.dump(recordingFile);
        }
        var events = RecordingFile.readAllEvents(recordingFile).stream().filter(e ->
                e.getEventType().getName().equals("io.hyperraft.OutboundPublication")).toList();
        assertFalse(events.isEmpty(), "actual javaagent events required");
        assertFalse(events.stream().anyMatch(e -> e.getBoolean("failed")));
        for (String stage : List.of("ADMITTED", "ENCODING", "FRAME_CLOSED")) {
            assertEquals(4, events.stream().filter(e -> e.getString("stage").equals(stage)).count(), stage);
        }
        for (String stage : List.of("CLAIM_COMMIT", "OFFER_ACCEPTED")) {
            assertEquals(2, events.stream().filter(e -> e.getString("stage").equals(stage)).count(), stage);
        }
        for (long id = 1; id <= 4; id++) {
            long requestId = id;
            var frame = events.stream().filter(e -> e.getLong("requestId") == requestId).toList();
            assertEquals(1, frame.stream().map(e -> e.getLong("frameId")).distinct().count());
            var admitted = frame.stream().filter(e -> e.getString("stage").equals("ADMITTED")).findFirst().orElseThrow();
            var encoded = frame.stream().filter(e -> e.getString("stage").equals("ENCODING")).findFirst().orElseThrow();
            var published = frame.stream().filter(e -> List.of("CLAIM_COMMIT", "OFFER_ACCEPTED")
                    .contains(e.getString("stage"))).findFirst().orElseThrow();
            assertNotEquals(admitted.getThread().getJavaThreadId(), encoded.getThread().getJavaThreadId());
            assertTrue(admitted.getLong("endNanos") <= encoded.getLong("startNanos"));
            assertTrue(encoded.getLong("endNanos") <= published.getLong("startNanos"));
            assertEquals("group", admitted.getString("group"));
        }
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(recordingFile)));
        var agents = ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .filter(argument -> argument.startsWith("-javaagent:")).toList();
        assertEquals(1, agents.size());
        Path harness = Path.of(agents.getFirst().substring("-javaagent:".length()));
        String harnessDigest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(harness)));
        Files.writeString(evidence.resolve("publication.json"), BenchmarkReporter.json(Map.ofEntries(
                Map.entry("status", "PASS"), Map.entry("purpose", "NATIVE_AGENT_CORRECTNESS_ONLY"),
                Map.entry("timedCases", 0), Map.entry("messages", 4), Map.entry("claimCommits", 2),
                Map.entry("positiveOffers", 2), Map.entry("bothEncodingRepresentations", true),
                Map.entry("receiverBytesMatched", true), Map.entry("crossThreadIdentityVerified", true),
                Map.entry("recordingSha256", digest), Map.entry("harnessSha256", harnessDigest))) + "\n");
    }

    private static Endpoint endpoint() throws Exception {
        try (var socket = new ServerSocket(0)) {
            return new Endpoint("127.0.0.1", socket.getLocalPort());
        }
    }
}

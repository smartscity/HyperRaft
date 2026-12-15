package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.storage.file.ReplicaStorageDirectory;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Exercises the opt-in journal through three real Aeron servers and the typed
 * client. The former Leader rejoins after writes in a newer term and then
 * replays its own files without any other replica available to repair them.
 */
@Isolated("Journal selection is a process-wide startup option")
final class JournalRecoveryAcceptanceTest {
    private static final String OPTION = "hyperraft.experimental.journalV2";
    private static final List<Long> HISTORY = List.of(5L, 7L, 11L, 13L);

    @ParameterizedTest
    @CsvSource({"false,false,false,false,false", "true,false,false,false,false", "true,true,false,false,false",
            "true,true,true,false,false", "true,true,true,true,false", "true,true,true,false,true"})
    void acknowledgedHistorySurvivesLeaderReplacementAndOfflineReplay(
            boolean pipeline, boolean tuned, boolean lookahead, boolean combined, boolean cost,
            @TempDir Path root) throws Exception {
        String previous = System.setProperty(OPTION, "true");
        String ordered = System.setProperty("hyperraft.experimental.orderedWrites", Boolean.toString(pipeline));
        String grouped = System.setProperty("hyperraft.experimental.writePipeline", Boolean.toString(pipeline));
        var tuning = new java.util.LinkedHashMap<String, String>();
        for (String key : List.of("adaptiveAck", "efficientDispatch", "followerCoalescing", "batchPolicy")) {
            String name = "hyperraft.experimental." + key;
            tuning.put(name, System.setProperty(name, Boolean.toString(tuned)));
        }
        for (String key : List.of("multiReserve", "commitSharing", "replicaIdle", "applyWakeup")) {
            String name = "hyperraft.experimental." + key;
            tuning.put(name, System.setProperty(name, Boolean.toString(lookahead)));
        }
        String fanout = "hyperraft.experimental.peerFanout";
        tuning.put(fanout, System.setProperty(fanout, Boolean.toString(combined || cost)));
        for (String key : List.of("applyBatchRead", "pairedAcks")) {
            String name = "hyperraft.experimental." + key;
            tuning.put(name, System.setProperty(name, Boolean.toString(combined)));
        }
        for (String key : List.of("compactEncoding", "leanPolling", "commitCarry")) {
            String name = "hyperraft.experimental." + key;
            tuning.put(name, System.setProperty(name, Boolean.toString(cost)));
        }
        try (var cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int former = cluster.awaitLeader();
            assertJournalFiles(root, cluster);
            cluster.connectClient(former);
            assertEquals(5L, cluster.write(5));
            assertEquals(12L, cluster.write(7));
            var original = cluster.counter(former);
            assertEquals(HISTORY.subList(0, 2), original.appliedAmounts());
            long term = cluster.nodeView(former).currentTerm();

            cluster.stopNode(former);
            int successor = cluster.awaitNewLeader(former);
            assertNotEquals(former, successor);
            assertTrue(cluster.nodeView(successor).currentTerm() > term);
            cluster.connectClient(successor);
            assertEquals(12L, cluster.query());
            assertEquals(23L, cluster.write(11));
            assertEquals(36L, cluster.write(13));
            long acknowledged = cluster.applyView(successor).appliedIndex();

            cluster.startNode(former);
            assertNotSame(original, cluster.counter(former));
            cluster.awaitCommitted(acknowledged);
            cluster.awaitApplied(acknowledged);
            cluster.awaitConverged(36, HISTORY);
            assertEquals(36L, cluster.query());
            assertJournalFiles(root, cluster);
            verifyLocalReplay(cluster, former, acknowledged);
        } finally {
            restore(OPTION, previous);
            restore("hyperraft.experimental.orderedWrites", ordered);
            restore("hyperraft.experimental.writePipeline", grouped);
            tuning.forEach(JournalRecoveryAcceptanceTest::restore);
        }
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    /**
     * A newly created StateMachine must recover the exact acknowledged
     * commands before this lone voter can form a quorum.
     */
    private static void verifyLocalReplay(RaftClusterHarness cluster, int former, long acknowledged) {
        var caughtUp = cluster.counter(former);
        for (int node = 0; node < cluster.nodeCount(); node++) {
            cluster.stopNode(node);
        }
        cluster.startNode(former);
        var replayed = cluster.counter(former);
        assertNotSame(caughtUp, replayed);
        assertTrue(cluster.nodeView(former).commitIndex() >= acknowledged);
        assertEquals(cluster.nodeView(former).commitIndex(), cluster.applyView(former).appliedIndex());
        assertEquals(HISTORY, replayed.appliedAmounts());
        assertEquals(36L, replayed.observedValue());
    }

    /**
     * Check both the directory guard and the actual format of each replica.
     */
    private static void assertJournalFiles(Path root, RaftClusterHarness cluster) throws IOException {
        for (int node = 0; node < cluster.nodeCount(); node++) {
            Path directory = ReplicaStorageDirectory.at(root.resolve("storage"),
                    cluster.nodeId(node), RaftClusterHarness.GROUP).path();
            assertEquals("HRJ2", Files.readString(directory.resolve("segments/.journal-v2")));
            try (var input = new DataInputStream(Files.newInputStream(directory.resolve("log.meta")))) {
                assertEquals(0x4852504a, input.readInt(), "HRPJ journal magic");
                assertEquals(2, input.readInt(), "journal format version");
            }
        }
    }
}

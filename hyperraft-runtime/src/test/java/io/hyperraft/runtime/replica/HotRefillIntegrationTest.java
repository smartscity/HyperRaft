package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.replica.ReplicaElectionPersistenceTest.Fixture;
import io.hyperraft.storage.log.LogIoObserver;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Keep one real peer window full while an independent voter supplies the
 * quorum. A late cumulative reply must enable two distinct contiguous sends
 * on the same dispatcher step without confirming either new request.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
final class HotRefillIntegrationTest {
    @Test
    void laggingPeerCanRefillBothSlotsAfterQuorumProgress(@TempDir Path root) throws Exception {
        var saved = new HashMap<String, String>();
        for (var feature : List.of("orderedWrites", "writePipeline", "journalV2", "adaptiveAck",
                "pacedOffers", "coordinatedWrites", "creditWindow", "pairedDispatch")) {
            String key = "hyperraft.experimental." + feature;
            saved.put(key, System.setProperty(key, "true"));
        }
        try (var fixture = new Fixture(root, 2, LogIoObserver.DISABLED)) {
            fixture.electAndCommitNoOp();
            fixture.enqueueWrites(128);
            fixture.replica.step();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 65);
            fixture.stepWithIo();
            fixture.stepWithIo();
            fixture.acknowledgeFromB(fixture.sentAfterIndexTwo().getLast(), 129);
            fixture.stepWithIo();
            assertEquals(129, fixture.log.commitIndex());

            var slow = new NodeId("c");
            var sent = fixture.sentDataTo(slow);
            var old = sent.getLast();
            long through = RaftPeerCodec.replication(old.payload()).entries().getLast().index();
            var ack = new PeerMessage(MessageType.REPLICATION_RESULT, old.requestId(),
                    old.clusterId(), old.groupId(), slow,
                    RaftPeerCodec.encode(new ReplicationResult(1, true, through, 0)));
            fixture.replica.onPeerMessage(ack);
            fixture.replica.step();
            var after = fixture.sentDataTo(slow);
            assertEquals(sent.size() + 2, after.size());
            var first = after.get(sent.size());
            var second = after.getLast();
            assertNotEquals(first.requestId(), second.requestId());
            assertEquals(through, RaftPeerCodec.replication(first.payload()).prevLogIndex());
            assertEquals(through + 32, RaftPeerCodec.replication(second.payload()).prevLogIndex());
            assertEquals(through, fixture.replica.progress(slow).matchIndex());
            fixture.replica.onPeerMessage(ack);
            fixture.replica.step();
            assertEquals(through, fixture.replica.progress(slow).matchIndex());
            assertEquals(after.size(), fixture.sentDataTo(slow).size());
        } finally {
            saved.forEach((key, value) -> {
                if (value == null) {
                    System.clearProperty(key);
                } else {
                    System.setProperty(key, value);
                }
            });
        }
    }
}

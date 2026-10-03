package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Architecture gate: admitted peer work must never disappear on overload. */
final class ReplicaInboxBackpressureTest {
    @Test
    void fullPeerInbox_reportsBackpressureInsteadOfSilentlyDroppingMessage() {
        ClusterId clusterId = new ClusterId("inbox-test");
        GroupId groupId = new GroupId("group");
        NodeId local = new NodeId("local");
        NodeId peer = new NodeId("peer");
        Membership membership = Membership.stable(0, Set.of(
                new Member(local, MembershipRole.VOTER),
                new Member(peer, MembershipRole.VOTER)));
        ReplicaTopology topology = new ReplicaTopology(clusterId, groupId, local,
                membership, Map.of(local, new Endpoint("127.0.0.1", 20101),
                        peer, new Endpoint("127.0.0.1", 20102)));
        ReplicaInbox inbox = new ReplicaInbox(topology);
        inbox.start();
        for (int request = 0; request < 4096; request++) {
            inbox.receive(new PeerMessage(MessageType.VOTE, request, clusterId,
                    groupId, peer, new byte[0]));
        }

        RuntimeFailure failure = assertThrows(RuntimeFailure.class,
                () -> inbox.receive(new PeerMessage(MessageType.VOTE, 4096,
                        clusterId, groupId, peer, new byte[0])));
        assertEquals(RuntimeFailure.Reason.BACKPRESSURE, failure.reason());
    }
}

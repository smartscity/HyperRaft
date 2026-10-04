package io.hyperraft.transport.rpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies exact frame round trips and rejection of truncated control frames.
 */
final class AdminRpcCodecTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final GroupMembershipConfig SEED = new GroupMembershipConfig(
            Set.of(A), Set.of(B));

    @Test
    void requestAndObservationRoundTripWithAbsentOptionalLeaderHint() {
        AdminRequest request = new AdminRequest(7, CLUSTER, GROUP,
                new Endpoint("127.0.0.1", 20555), new AdminCommand.Observe());
        assertEquals(request, AdminRpcCodec.decodeRequest(AdminRpcCodec.encodeRequest(request)));

        AdminNodeView view = new AdminNodeView(A, true, true,
                GroupMembership.bootstrap(SEED), true, null, 2, 9,
                8, false, Map.of(B, 9L));
        AdminResponse response = new AdminResponse(7, AdminStatus.SUCCESS,
                null, view, null);
        assertEquals(response,
                AdminRpcCodec.decodeResponse(AdminRpcCodec.encodeResponse(response)));
        assertEquals(AdminNodeView.unhosted(B), AdminRpcCodec.decodeResponse(
                AdminRpcCodec.encodeResponse(new AdminResponse(8, AdminStatus.SUCCESS,
                        null, AdminNodeView.unhosted(B), null))).nodeView());
    }

    @Test
    void membershipCommandAndFailureRoundTrip() {
        AdminRequest request = new AdminRequest(11, CLUSTER, GROUP,
                new Endpoint("127.0.0.1", 20556),
                new AdminCommand.ChangeMembership(
                        AdminCommand.ChangeMembership.Action.REPLACE_VOTER,
                        B, A, false));
        assertEquals(request, AdminRpcCodec.decodeRequest(AdminRpcCodec.encodeRequest(request)));
        AdminResponse failure = AdminResponse.failure(11, AdminStatus.NOT_LEADER, B);
        assertEquals(failure,
                AdminRpcCodec.decodeResponse(AdminRpcCodec.encodeResponse(failure)));
    }

    @Test
    void tornAndOversizedFramesFailBeforeDispatch() {
        byte[] encoded = AdminRpcCodec.encodeRequest(new AdminRequest(1, CLUSTER,
                GROUP, new Endpoint("127.0.0.1", 20557),
                new AdminCommand.EnsureReplica(SEED)));
        assertThrows(IllegalArgumentException.class,
                () -> AdminRpcCodec.decodeRequest(Arrays.copyOf(encoded, encoded.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> AdminRpcCodec.decodeRequest(new byte[65_537]));
    }

    @Test
    void snapshotCommandsAndSafeDescriptorRoundTrip() {
        Endpoint reply = new Endpoint("127.0.0.1", 20558);
        for (AdminCommand command : new AdminCommand[] {
                new AdminCommand.CaptureSnapshot(),
                new AdminCommand.ObserveSnapshot()}) {
            AdminRequest request = new AdminRequest(13, CLUSTER, GROUP, reply, command);
            assertEquals(request,
                    AdminRpcCodec.decodeRequest(AdminRpcCodec.encodeRequest(request)));
        }
        AdminResponse response = new AdminResponse(13, AdminStatus.SUCCESS,
                null, null, null, new AdminSnapshotView(true, 91, 3, 4096));
        assertEquals(response,
                AdminRpcCodec.decodeResponse(AdminRpcCodec.encodeResponse(response)));
    }
}

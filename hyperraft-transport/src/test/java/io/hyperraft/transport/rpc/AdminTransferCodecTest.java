package io.hyperraft.transport.rpc;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferObservation;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.core.leadership.TransferReceipt;
import io.hyperraft.core.leadership.TransferRetirementProof;
import io.hyperraft.core.leadership.TransferTicket;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerProtocolCodec;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminTransferCodecTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId SOURCE = new NodeId("source");
    private static final NodeId TARGET = new NodeId("target");
    private static final ReplicaIncarnation SOURCE_INC = ReplicaIncarnation.fresh();
    private static final long LARGE = 9_007_199_254_741_001L;

    @Test
    void allNineCommandsAndFourResultsPreserveExactEvidence() {
        TransferTicket ticket = ticket(TransferPurpose.TRANSFER);
        TransferTicket recovery = ticket(TransferPurpose.REVALIDATE_TERM);
        var receipt = new TransferReceipt(ticket, UUID.randomUUID(), UUID.randomUUID(),
                TransferReceipt.Kind.SOURCE_CLOSED_NO_TRIGGER);
        var proof = new TransferRetirementProof(ticket, receipt, null, null);
        List<AdminCommand> commands = List.of(
                new AdminTransferCommand.Prepare(ticket.intent(), 3_000_000_000L),
                new AdminTransferCommand.Start(ticket, 3_000_000_000L),
                new AdminTransferCommand.Inspect(ticket),
                new AdminTransferCommand.RetireSource(ticket, receipt.recoveryAttemptId(), receipt.nonce()),
                new AdminTransferCommand.RetireTarget(ticket, receipt.recoveryAttemptId(), receipt.nonce()),
                new AdminTransferCommand.Confirm(UUID.randomUUID(), 1, LARGE, "a".repeat(64), 3000),
                new AdminTransferCommand.PrepareRevalidation(ticket, recovery.recoveryAttemptId(), 3000),
                new AdminTransferCommand.Revalidate(recovery, 3000),
                new AdminTransferCommand.InstallProof(proof));
        for (AdminCommand command : commands) {
            var request = request(command);
            byte[] encoded = AdminRpcCodec.encodeRequest(request);
            assertEquals(6, encoded[0]);
            assertEquals(request, AdminRpcCodec.decodeRequest(encoded));
            assertMalformed(encoded, true);
        }
        var confirmation = new LeadershipConfirmation(CLUSTER, GROUP, SOURCE, SOURCE_INC,
                8, LARGE, "a".repeat(64), LARGE + 1, UUID.randomUUID());
        List<AdminPayload> results = List.of(new AdminTransferPayload.Prepared(ticket),
                new AdminTransferPayload.Observed(new TransferObservation(ticket,
                        TransferObservation.Phase.CLOSED, TransferObservation.Reason.OBSERVED,
                        LARGE, receipt)), new AdminTransferPayload.Retired(receipt),
                new AdminTransferPayload.Confirmed(confirmation));
        for (AdminPayload payload : results) {
            var response = AdminResponse.observed(1, payload);
            byte[] encoded = AdminRpcCodec.encodeResponse(response);
            assertEquals(response, AdminRpcCodec.decodeResponse(encoded));
            assertMalformed(encoded, false);
        }
    }

    @Test
    void rejectsMixedScopeAndPreservesTypedRejectionWithoutChangingLegacyFailures() {
        TransferTicket ticket = ticket(TransferPurpose.TRANSFER);
        assertThrows(IllegalArgumentException.class, () -> new AdminRequest(1, CLUSTER,
                new GroupId("wrong"), new Endpoint("localhost", 1234),
                new AdminTransferCommand.Start(ticket, 10)));
        for (AdminReason reason : AdminReason.values()) {
            var response = AdminResponse.rejected(1, AdminStatus.CONFLICT, reason);
            byte[] encoded = AdminRpcCodec.encodeResponse(response);
            assertEquals(java.util.EnumSet.range(AdminReason.TRANSFER_API_UPGRADE_REQUIRED,
                    AdminReason.UNKNOWN_OUTCOME).contains(reason) ? 6 : 7, encoded[0]);
            assertEquals(response, AdminRpcCodec.decodeResponse(encoded));
            assertMalformed(encoded, false);
        }
        var legacy = AdminResponse.failure(1, AdminStatus.TIMEOUT, null);
        assertEquals(5, AdminRpcCodec.encodeResponse(legacy)[0]);
        assertEquals(legacy, AdminRpcCodec.decodeResponse(AdminRpcCodec.encodeResponse(legacy)));

        var payload = new AdminTransferPayload.Confirmed(new LeadershipConfirmation(
                CLUSTER, GROUP, SOURCE, SOURCE_INC, 8, LARGE, "a".repeat(64), LARGE, UUID.randomUUID()));
        byte[] original = AdminRpcCodec.encodeResponse(AdminResponse.observed(1, payload));
        String json = new String(original, StandardCharsets.ISO_8859_1);
        assertTrue(json.contains("\"" + LARGE + "\""));
        byte[] wrong = json.replace("\"" + LARGE + "\"", " " + LARGE + " ")
                .getBytes(StandardCharsets.ISO_8859_1);
        assertThrows(IllegalArgumentException.class, () -> AdminRpcCodec.decodeResponse(wrong));
    }

    @Test
    void upgradedPeerAcceptsOrdinaryV1ButRejectsBareV1TimeoutNow() {
        var ordinary = new PeerMessage(MessageType.VOTE, 1, CLUSTER, GROUP, SOURCE, new byte[0]);
        byte[] encoded = PeerProtocolCodec.encode(ordinary);
        assertEquals(1, encoded[0]);
        assertEquals(ordinary.type(), PeerProtocolCodec.decode(encoded).type());
        var trigger = new PeerMessage(MessageType.TIMEOUT_NOW, 1, CLUSTER, GROUP, SOURCE, new byte[16]);
        byte[] frame = PeerProtocolCodec.encode(trigger);
        assertEquals(2, frame[0]);
        frame[0] = 1;
        assertThrows(IllegalArgumentException.class, () -> PeerProtocolCodec.decode(frame));
    }

    private static AdminRequest request(AdminCommand command) {
        return new AdminRequest(1, CLUSTER, GROUP, new Endpoint("localhost", 1234), command);
    }

    private static TransferTicket ticket(TransferPurpose purpose) {
        NodeId target = purpose == TransferPurpose.TRANSFER ? TARGET : SOURCE;
        return new TransferTicket(UUID.randomUUID(), CLUSTER, GROUP, SOURCE, SOURCE_INC,
                7, 3, target, purpose == TransferPurpose.TRANSFER ? ReplicaIncarnation.fresh() : SOURCE_INC,
                LARGE, "a".repeat(64), TransferIntent.digest(CLUSTER, GROUP, target, purpose),
                purpose, purpose == TransferPurpose.TRANSFER ? null : UUID.randomUUID());
    }

    private static void assertMalformed(byte[] frame, boolean request) {
        byte[] trailing = Arrays.copyOf(frame, frame.length + 1);
        byte[] truncated = Arrays.copyOf(frame, frame.length - 1);
        byte[] legacy = frame.clone();
        legacy[0] = 5;
        for (byte[] bad : List.of(trailing, truncated, legacy)) {
            assertThrows(IllegalArgumentException.class, () -> {
                if (request) {
                    AdminRpcCodec.decodeRequest(bad);
                } else {
                    AdminRpcCodec.decodeResponse(bad);
                }
            });
        }
    }
}

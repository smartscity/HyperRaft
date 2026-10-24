package io.hyperraft.transport.rpc;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReplicaStateCodecTest {
    @Test
    void stateRoundTripsWithoutRoundingIndicesAndKeepsLegacyReadsOnV5() {
        var value = sample();
        var response = AdminResponse.observed(7, value);
        byte[] frame = AdminRpcCodec.encodeResponse(response);
        assertEquals(6, frame[0]);
        assertEquals(response, AdminRpcCodec.decodeResponse(frame));
        assertTrue(new String(frame, StandardCharsets.UTF_8)
                .contains("\"commitIndex\":\"9007199254740993\""));
        var old = new AdminRequest(3, new ClusterId("c"), new GroupId("g"),
                new Endpoint("127.0.0.1", 20001), new AdminCommand.Observe());
        assertEquals(5, AdminRpcCodec.encodeRequest(old)[0]);
        var request = new AdminRequest(4, old.clusterId(), old.groupId(), old.replyEndpoint(),
                new AdminCommand.ObserveReplicaState(new NodeId("learner")));
        byte[] newFrame = AdminRpcCodec.encodeRequest(request);
        assertEquals(request, AdminRpcCodec.decodeRequest(newFrame));
        newFrame[0] = 5;
        assertThrows(IllegalArgumentException.class, () -> AdminRpcCodec.decodeRequest(newFrame));
        assertThrows(IllegalArgumentException.class,
                () -> AdminRpcCodec.decodeResponse(Arrays.copyOf(frame, frame.length - 1)));
        assertThrows(IllegalArgumentException.class,
                () -> AdminRpcCodec.decodeResponse(Arrays.copyOf(frame, frame.length + 1)));
    }

    @Test
    void capabilitiesAreIndependentOfEnvelopeVersion() {
        var response = AdminResponse.observed(2, new AdminCapabilities(1, "n",
                Map.of("replica-state-v1", AdminCapabilities.Support.SUPPORTED,
                        "transfer-ticket-v1", AdminCapabilities.Support.UNSUPPORTED)));
        assertEquals(response, AdminRpcCodec.decodeResponse(AdminRpcCodec.encodeResponse(response)));
    }

    @Test
    void rejectsNumericLongsDuplicateFieldsAndMissingEvidence() {
        ByteBuffer encoded = ByteBuffer.allocate(65536);
        AdminObservationCodec.write(encoded, sample());
        encoded.flip();
        encoded.getInt();
        byte[] bytes = new byte[encoded.getInt()];
        encoded.get(bytes);
        String json = new String(bytes, StandardCharsets.UTF_8);
        for (String invalid : List.of(
                json.replace("\"sampleRevision\":\"1\"", "\"sampleRevision\":1"),
                json.replace("\"term\":\"7\"", "\"term\":\"7\",\"term\":\"8\""),
                json.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                json.replace("\"role\":\"LEARNER\"", "\"role\":\"CANDIDATE\""),
                json.replace("\"term\":\"7\",", ""),
                json + "{}")) {
            byte[] payload = invalid.getBytes(StandardCharsets.UTF_8);
            ByteBuffer body = ByteBuffer.allocate(payload.length + 8)
                    .putInt(1).putInt(payload.length).put(payload).flip();
            assertThrows(IllegalArgumentException.class,
                    () -> AdminObservationCodec.read(body, AdminReplicaState.class), invalid);
        }
    }

    private static AdminReplicaState sample() {
        return new AdminReplicaState(1, "c", "g", "learner", UUID.randomUUID(),
                1, "2026-10-20T00:00:00Z", 0, AdminReplicaState.Role.LEARNER,
                AdminReplicaState.Lifecycle.RUNNING, 7, "leader",
                new AdminReplicaState.Membership("STABLE", 0, "a".repeat(64), true,
                        List.of("leader"), List.of("learner")),
                new AdminReplicaState.Election(AdminReplicaState.ElectionPhase.NONE, null, null, null),
                new AdminReplicaState.Replication(AdminReplicaState.ReplicationPhase.LOG_CATCHING_UP,
                        "OBSERVED", "leader", 7L, 9007199254740993L, 9007199254740995L,
                        Map.of(), Map.of(), AdminReplicaState.Durability.SYNC_CONFIRMED),
                null, AdminReplicaState.Readiness.NOT_READY, "NOT_LEADER");
    }
}

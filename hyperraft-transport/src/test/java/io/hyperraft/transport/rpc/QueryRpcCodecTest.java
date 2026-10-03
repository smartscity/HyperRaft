package io.hyperraft.transport.rpc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

final class QueryRpcCodecTest {
    @Test
    void roundTripsRelativeTimeoutAndResultEnvelope() {
        QueryRequest request = new QueryRequest(42, new ClusterId("cluster"),
                new GroupId("group"), new Endpoint("127.0.0.1", 5000),
                ReadConsistency.LINEARIZABLE, 123_456_789L, new byte[] {1, 2, 3});
        QueryRequest decoded = QueryRpcCodec.decodeRequest(
                QueryRpcCodec.encodeRequest(request));
        assertEquals(request.requestId(), decoded.requestId());
        assertEquals(request.consistency(), decoded.consistency());
        assertEquals(request.timeoutNanos(), decoded.timeoutNanos());
        assertArrayEquals(request.queryPayload(), decoded.queryPayload());

        QueryResponse response = new QueryResponse(42, QueryStatus.SUCCESS,
                new NodeId("leader"), new byte[] {9, 8});
        QueryResponse result = QueryRpcCodec.decodeResponse(
                QueryRpcCodec.encodeResponse(response));
        assertEquals(response.status(), result.status());
        assertEquals(response.leaderHint(), result.leaderHint());
        assertArrayEquals(response.resultPayload(), result.resultPayload());
    }

    @Test
    void rejectsInvalidTimeoutAndMalformedFrame() {
        QueryRequest request = new QueryRequest(1, new ClusterId("cluster"),
                new GroupId("group"), new Endpoint("127.0.0.1", 5000),
                ReadConsistency.LOCAL, 1, new byte[0]);
        assertThrows(IllegalArgumentException.class, () -> new QueryRequest(1,
                request.clusterId(), request.groupId(), request.replyEndpoint(),
                ReadConsistency.LOCAL, 0, new byte[0]));
        byte[] encoded = QueryRpcCodec.encodeRequest(request);
        ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
                .putLong(encoded.length - Long.BYTES - Integer.BYTES, 0);
        assertThrows(IllegalArgumentException.class,
                () -> QueryRpcCodec.decodeRequest(encoded));
        assertThrows(IllegalArgumentException.class,
                () -> QueryRpcCodec.decodeResponse(new byte[] {QueryRpcCodec.VERSION}));
    }
}

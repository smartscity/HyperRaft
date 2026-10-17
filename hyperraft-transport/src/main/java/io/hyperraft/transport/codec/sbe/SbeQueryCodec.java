package io.hyperraft.transport.codec.sbe;

import io.hyperraft.core.query.Query;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import lombok.RequiredArgsConstructor;

/**
 * Adapts immutable SBE bindings to queries and their explicitly bound results.
 */
@RequiredArgsConstructor
final class SbeQueryCodec implements QueryCodec {
    private final SbeBindings bindings;

    @Override
    public byte[] encodeQuery(Query<?> query) {
        return bindings.encodeRequest(query, Query.class, QueryRpcCodec.MAX_PAYLOAD_BYTES);
    }

    @Override
    public Query<?> decodeQuery(byte[] payload) {
        return (Query<?>) bindings.decodeRequest(payload, Query.class, QueryRpcCodec.MAX_PAYLOAD_BYTES);
    }

    @Override
    public byte[] encodeResult(Query<?> query, Object result) {
        return bindings.encodeResult(query, result, Query.class, QueryRpcCodec.MAX_PAYLOAD_BYTES);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R decodeResult(Query<R> query, byte[] payload) {
        return (R) bindings.decodeResult(query, payload, Query.class, QueryRpcCodec.MAX_PAYLOAD_BYTES);
    }
}

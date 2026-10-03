package io.hyperraft.transport.codec;

import io.hyperraft.core.query.Query;

/**
 * One application-wide binary contract shared by Query clients and servers.
 */
public interface QueryCodec {
    byte[] encodeQuery(Query<?> query);
    Query<?> decodeQuery(byte[] payload);
    byte[] encodeResult(Query<?> query, Object result);
    <R> R decodeResult(Query<R> query, byte[] payload);
}

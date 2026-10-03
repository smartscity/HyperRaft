package io.hyperraft.transport.aeron.rpc;

import io.aeron.Aeron;
import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;

import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Bounded publication ownership. Access is serialized by the outbound lane.
 */
@RequiredArgsConstructor
final class RpcPublications implements AutoCloseable {
    private final Aeron aeron;
    private final int stream;
    private final int capacity;
    private final Map<Endpoint, Publication> publications = new LinkedHashMap<>();

    Publication get(Endpoint target) {
        Publication existing = publications.get(target);
        if (existing != null) {
            return existing;
        }
        if (publications.size() == capacity) {
            publications.remove(publications.keySet().iterator().next()).close();
        }
        Publication created = aeron.addPublication(channel(target), stream);
        publications.put(target, created);
        return created;
    }

    static String channel(Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    @Override
    public void close() {
        publications.values().forEach(Publication::close);
        publications.clear();
    }
}

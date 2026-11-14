package io.hyperraft.transport.codec.sbe;

import static io.hyperraft.transport.codec.sbe.SbeCodecException.Reason.UNKNOWN_TYPE;
import static io.hyperraft.transport.codec.sbe.SbeCodecException.Reason.VALUE_TYPE;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.nio.ByteBuffer;

/**
 * Owns a finite immutable catalog of request identities and their result mappings.
 *
 * <p>All registration validation occurs at construction, never on a request path.
 */
final class SbeBindings {
    private final Map<Class<?>, Exchange> requests;
    private final Map<Integer, Exchange> inbound;

    SbeBindings(List<Registration> registrations) {
        Map<Class<?>, Exchange> requests = new HashMap<>();
        Map<Integer, Exchange> inbound = new HashMap<>();
        Map<Integer, SbeMessageCodec<?>> identities = new HashMap<>();
        for (Registration registration : registrations) {
            var request = new SbePayload<>(registration.request());
            var result = new SbePayload<>(registration.result());
            if (!registration.contract().isAssignableFrom(request.javaType())) {
                throw new IllegalArgumentException("SBE request has the wrong Core contract");
            }
            var exchange = new Exchange(request, result, registration.contract());
            if (requests.putIfAbsent(request.javaType(), exchange) != null) {
                throw new IllegalArgumentException("duplicate SBE request class");
            }
            registerIdentity(identities, request.identity(), registration.request());
            registerIdentity(identities, result.identity(), registration.result());
            inbound.put(request.identity(), exchange);
        }
        this.requests = Map.copyOf(requests);
        this.inbound = Map.copyOf(inbound);
    }

    byte[] encodeRequest(Object request, Class<?> contract, int maxBytes) {
        return exchange(request, contract).request().encode(request, maxBytes);
    }

    int requestLength(Object request, Class<?> contract, int maxBytes) {
        return exchange(request, contract).request().encodedLength(request, maxBytes);
    }

    void encodeRequestTo(Object request, Class<?> contract, int maxBytes, ByteBuffer destination) {
        exchange(request, contract).request().encodeTo(request, maxBytes, destination);
    }

    int resultLength(Object request, Object result, Class<?> contract, int maxBytes) {
        return exchange(request, contract).result().encodedLength(result, maxBytes);
    }

    void encodeResultTo(Object request, Object result, Class<?> contract, int maxBytes,
                        ByteBuffer destination) {
        exchange(request, contract).result().encodeTo(result, maxBytes, destination);
    }

    Object decodeRequest(byte[] payload, Class<?> contract, int maxBytes) {
        Exchange exchange = inbound.get(SbePayload.identity(payload, maxBytes));
        if (exchange == null || exchange.contract() != contract) {
            throw new SbeCodecException(UNKNOWN_TYPE, "unregistered SBE request identity");
        }
        Object value = exchange.request().decode(payload, maxBytes);
        if (value == null) {
            throw new SbeCodecException(VALUE_TYPE, "SBE requests cannot be null");
        }
        return value;
    }

    byte[] encodeResult(Object request, Object result, Class<?> contract, int maxBytes) {
        return exchange(request, contract).result().encode(result, maxBytes);
    }

    Object decodeResult(Object request, byte[] payload, Class<?> contract, int maxBytes) {
        return exchange(request, contract).result().decode(payload, maxBytes);
    }

    private Exchange exchange(Object request, Class<?> contract) {
        if (request == null) {
            throw new SbeCodecException(VALUE_TYPE, "SBE requests cannot be null");
        }
        Exchange exchange = requests.get(request.getClass());
        if (exchange == null || exchange.contract() != contract) {
            throw new SbeCodecException(UNKNOWN_TYPE, "unregistered SBE request class");
        }
        return exchange;
    }

    private static void registerIdentity(
            Map<Integer, SbeMessageCodec<?>> identities, int identity, SbeMessageCodec<?> codec) {
        SbeMessageCodec<?> previous = identities.putIfAbsent(identity, codec);
        if (previous != null && previous != codec) {
            throw new IllegalArgumentException("duplicate SBE schema/template identity");
        }
    }

    /**
     * Captures one application request/result pair before validated assembly.
     */
    record Registration(SbeMessageCodec<?> request, SbeMessageCodec<?> result, Class<?> contract) {
        Registration {
            Objects.requireNonNull(request, "request");
            Objects.requireNonNull(result, "result");
            Objects.requireNonNull(contract, "contract");
        }
    }

    /**
     * Associates a validated request layout with its only permitted result layout.
     */
    private record Exchange(SbePayload<?> request, SbePayload<?> result, Class<?> contract) {}
}

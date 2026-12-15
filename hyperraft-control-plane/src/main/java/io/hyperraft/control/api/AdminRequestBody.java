package io.hyperraft.control.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import io.hyperraft.control.operation.ControlFailure;
import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;

/**
 * Owns bounded Admin request parsing and consumption before connection reuse.
 *
 * <p>The current HTTP worker performs reads; this adapter retains no request
 * state. Early rejections consume their ignored bodies before publishing the
 * final response. An unread body beyond the discard bound disables reuse.
 */
@RequiredArgsConstructor
final class AdminRequestBody {
    static final int MAX_BYTES = 16 * 1024;
    private final ObjectMapper json;

    /**
     * Reads one JSON object within the existing 16 KiB mutation contract.
     */
    JsonNode read(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        byte[] raw = exchange.getRequestBody().readNBytes(MAX_BYTES + 1);
        if (raw.length > MAX_BYTES) {
            exchange.getResponseHeaders().set("Connection", "close");
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        try {
            JsonNode parsed = json.readTree(raw);
            if (parsed == null || !parsed.isObject()) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
            return parsed;
        } catch (JsonProcessingException failure) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
    }

    /**
     * Rejects unknown fields on closed S1 and S2 objects, including nested ones.
     * The route still selects its required fields and their value constraints.
     */
    static void fields(JsonNode value, Set<String> allowed) {
        if (value == null || !value.isObject()) {
            throw new IllegalArgumentException("expected JSON object");
        }
        value.fieldNames().forEachRemaining(name -> {
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("unexpected field");
            }
        });
    }

    /**
     * Enforces the existing text bound for membership and transfer fields.
     */
    static String required(JsonNode body, String name) {
        JsonNode value = body.path(name);
        if (!value.isTextual() || value.textValue().isBlank()
                || value.textValue().length() > 256) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return value.textValue();
    }

    /**
     * Consumes at most 16 KiB plus one byte before sending an existing response.
     *
     * <p>Ignored content is not parsed and cannot replace the route's error code.
     * Connection closure handles larger unread bodies; the application does not
     * perform an unbounded drain or admit the next exchange during this read.
     */
    void discardBeforeResponse(HttpExchange exchange) throws IOException {
        if ("close".equalsIgnoreCase(exchange.getResponseHeaders().getFirst("Connection"))) {
            return;
        }
        if (exchange.getRequestBody().readNBytes(MAX_BYTES + 1).length > MAX_BYTES) {
            exchange.getResponseHeaders().set("Connection", "close");
        }
    }
}

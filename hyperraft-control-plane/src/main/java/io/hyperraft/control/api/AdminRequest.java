package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.security.ControlPrincipal;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Binds an authenticated request to one HTTP worker for the duration of dispatch.
 *
 * <p>Only path and query are parsed up front. Routes can reject a request before
 * reading JSON or requiring a mutation key. The exchange never leaves this adapter.
 */
@Accessors(fluent = true)
final class AdminRequest {
    static final String ROOT = "/api/v1/";

    private final HttpExchange exchange;
    private final AdminRequestBody reader;
    @Getter
    private final ControlPrincipal principal;
    @Getter
    private final List<String> path;
    @Getter
    private final Map<String, String> query;

    AdminRequest(HttpExchange exchange, AdminRequestBody reader, ControlPrincipal principal) {
        this.exchange = exchange;
        this.reader = reader;
        this.principal = principal;
        String relative = exchange.getRequestURI().getPath().substring(ROOT.length());
        path = Arrays.stream(relative.split("/"))
                .filter(segment -> !segment.isEmpty())
                .map(AdminRequest::segment)
                .toList();
        if (path.isEmpty()) {
            throw missing();
        }
        query = parseQuery(exchange.getRequestURI().getRawQuery());
    }

    String method() {
        return exchange.getRequestMethod();
    }

    /**
     * Rejects unknown verb and path combinations before capability dispatch.
     */
    void require(String method, int size) {
        if (!method.equals(method()) || path.size() != size) {
            throw missing();
        }
    }

    static ControlFailure missing() {
        return new ControlFailure(ControlFailure.Code.NOT_FOUND);
    }

    /**
     * Reads the bounded body once, only on routes accepting JSON.
     */
    JsonNode body() throws IOException {
        return reader.read(exchange);
    }

    /**
     * Distinguishes legacy cancellation from a malformed versioned request.
     */
    boolean hasMutationHeaders() {
        var headers = exchange.getRequestHeaders();
        return headers.containsKey("Idempotency-Key") && headers.containsKey("Content-Type");
    }

    /**
     * Resolves exactly one non-blank key under the Admin v1 length bound.
     */
    String idempotencyKey() {
        List<String> keys = exchange.getRequestHeaders().get("Idempotency-Key");
        if (keys == null || keys.size() != 1 || keys.getFirst().isBlank()
                || keys.getFirst().length() > 128) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return keys.getFirst();
    }

    private static Map<String, String> parseQuery(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        if (raw.length() > 2048) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String pair : raw.split("&")) {
            String[] split = pair.split("=", 2);
            if (split.length != 2 || result.putIfAbsent(segment(split[0]),
                    segment(split[1])) != null) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
        }
        return Map.copyOf(result);
    }

    private static String segment(String raw) {
        String decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        if (decoded.isBlank() || decoded.length() > 256 || decoded.contains("/")
                || decoded.contains("\\") || decoded.indexOf('\0') >= 0) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return decoded;
    }

    /**
     * Applies the legacy list bounds with the route's default page size.
     */
    Page page(int defaultLimit) {
        int offset = Integer.parseInt(query.getOrDefault("offset", "0"));
        int limit = query.containsKey("limit") ? Integer.parseInt(query.get("limit")) : defaultLimit;
        return new Page(offset, limit);
    }

    /**
     * Validated pagination for ID lists, operations and placement previews.
     */
    record Page(int offset, int limit) {
        Page {
            if (offset < 0 || limit < 1 || limit > 100) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
        }

        AdminResponse ids(List<String> all) {
            return AdminResponse.ok(Map.of(
                    "items", all.stream().skip(offset).limit(limit).toList(),
                    "offset", offset, "limit", limit, "total", all.size()));
        }
    }
}

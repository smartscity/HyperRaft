package io.hyperraft.control.api;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.rebalance.plan.RebalancePlanControl;
import io.hyperraft.control.security.ControlPrincipal;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Authenticates an Admin v1 exchange and dispatches it to one capability.
 *
 * <p>The route table is fixed at construction. Only this handler writes and
 * closes exchanges. {@link ControlHttpsServer} owns TLS and the bounded workers.
 */
public final class AdminApiHandler implements HttpHandler {
    private final AdminAuthenticator authenticator;
    private final Map<String, Route> routes;
    private final AdminErrors errors;
    private final ObjectMapper json = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private final AdminRequestBody requestBody = new AdminRequestBody(json);

    public AdminApiHandler(ControlApiServices services,
                           AdminAuthenticator authenticator) {
        this(services, authenticator, null);
    }

    public AdminApiHandler(ControlApiServices services,
                           AdminAuthenticator authenticator, InventoryApi inventoryReads) {
        this(services, authenticator, inventoryReads, null);
    }

    public AdminApiHandler(ControlApiServices services, AdminAuthenticator authenticator,
                           InventoryApi inventoryReads, ReplicaStateApi replicaStateReads) {
        this(services, authenticator, inventoryReads, replicaStateReads, null);
    }

    public AdminApiHandler(ControlApiServices services, AdminAuthenticator authenticator,
                           InventoryApi inventoryReads, ReplicaStateApi replicaStateReads,
                           LeadershipControl leadership) {
        this(services, authenticator, inventoryReads, replicaStateReads, leadership, null);
    }

    public AdminApiHandler(ControlApiServices services, AdminAuthenticator authenticator,
                           InventoryApi inventoryReads, ReplicaStateApi replicaStateReads,
                           LeadershipControl leadership,
                           RebalancePlanControl plans) {
        Objects.requireNonNull(services, "services");
        this.authenticator = Objects.requireNonNull(authenticator, "authenticator");
        var catalog = new OperationCatalog(services.operations(), leadership, plans);
        errors = new AdminErrors(catalog);
        var transfers = new LeadershipApi(leadership);
        var rebalance = new RebalanceApi(plans, services.authorization());
        var cluster = new ClusterApi(services, inventoryReads, rebalance);
        var groups = new GroupApi(services, replicaStateReads, transfers, rebalance);
        var operations = new OperationApi(services, catalog, transfers, rebalance);
        routes = Map.of(
                "health", cluster::health,
                "cluster", cluster::summary,
                "inventory", cluster::inventory,
                "nodes", cluster::nodes,
                "placement", cluster::placement,
                "capabilities", groups::capabilities,
                "groups", groups::groups,
                "diagnostics", groups::diagnostics,
                "rebalance", rebalance::plans,
                "operations", operations::dispatch);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try {
            AdminResponse response = dispatch(exchange);
            send(exchange, response.status(), response.body());
        } finally {
            exchange.close();
        }
    }

    /**
     * Authenticates before interpreting the request and translates failures
     * before any response bytes are written.
     */
    private AdminResponse dispatch(HttpExchange exchange) throws IOException {
        ControlPrincipal principal = null;
        try {
            if (!exchange.getRequestURI().getPath().startsWith(AdminRequest.ROOT)) {
                return AdminErrors.error(404, "NOT_FOUND");
            }
            principal = authenticate(exchange);
            if (principal == null) {
                exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                return AdminErrors.error(401, "UNAUTHENTICATED");
            }
            var request = new AdminRequest(exchange, requestBody, principal);
            Route route = routes.get(request.path().getFirst());
            if (route == null) {
                return AdminErrors.error(404, "NOT_FOUND");
            }
            return route.handle(request);
        } catch (RuntimeException failure) {
            return errors.response(principal, failure);
        }
    }

    private ControlPrincipal authenticate(HttpExchange exchange) {
        List<String> headers = exchange.getRequestHeaders().get("Authorization");
        if (headers == null || headers.size() != 1 || !headers.getFirst().startsWith("Bearer ")) {
            return null;
        }
        return authenticator.authenticate(headers.getFirst().substring("Bearer ".length()));
    }

    private void send(HttpExchange exchange, int status, Object payload)
            throws IOException {
        byte[] bytes = json.writeValueAsBytes(payload);
        requestBody.discardBeforeResponse(exchange);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @FunctionalInterface
    private interface Route {
        AdminResponse handle(AdminRequest request) throws IOException;
    }
}

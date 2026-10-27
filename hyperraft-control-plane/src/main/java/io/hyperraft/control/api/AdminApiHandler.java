package io.hyperraft.control.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.control.operation.OperationId;
import io.hyperraft.control.operation.OperationStatus;
import io.hyperraft.control.operation.OperationType;
import io.hyperraft.control.operation.OperationView;
import io.hyperraft.control.security.AuthorizationFailure;
import io.hyperraft.control.security.ControlPrincipal;
import io.hyperraft.control.security.ControlResource;
import io.hyperraft.control.security.Permission;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.LeadershipTransferJournal;
import io.hyperraft.control.leadership.TransferControlFailure;
import io.hyperraft.control.leadership.TransferReason;
import io.hyperraft.control.leadership.TransferRecovery;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Versioned HTTP adapter for Control capabilities.
 *
 * <p>This handler owns only authentication, bounded JSON decoding, route
 * mapping, and safe response projection. An {@link ControlHttpsServer} owns
 * TLS and request workers. HTTP requests never execute Raft mutations inline.
 */
public final class AdminApiHandler implements HttpHandler {
    private static final System.Logger LOG = System.getLogger(AdminApiHandler.class.getName());
    private static final int MAX_BODY = 16 * 1024;
    private static final String ROOT = "/api/v1";
    private final ControlApiServices services;
    private final AdminAuthenticator authenticator;
    private final InventoryApi inventoryReads;
    private final ReplicaStateApi replicaStateReads;
    private final LeadershipControl leadership;
    private final OperationCatalog operationCatalog;
    private final RebalanceApi rebalancePlans;
    private final ObjectMapper json = new ObjectMapper()
            .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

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
                           io.hyperraft.control.rebalance.plan.RebalancePlanControl plans) {
        this.services = Objects.requireNonNull(services, "services");
        this.authenticator = Objects.requireNonNull(authenticator, "authenticator");
        this.inventoryReads = inventoryReads;
        this.replicaStateReads = replicaStateReads;
        this.leadership = leadership;
        operationCatalog = new OperationCatalog(services.operations(), leadership, plans);
        rebalancePlans = plans == null ? null : new RebalanceApi(plans);
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        ControlPrincipal principal = null;
        try {
            if (!exchange.getRequestURI().getPath().startsWith(ROOT + "/")) {
                send(exchange, 404, error("NOT_FOUND", null));
                return;
            }
            principal = authenticate(exchange);
            RouteResult result = route(exchange, principal);
            send(exchange, result.status(), result.body());
        } catch (Unauthenticated failure) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
            send(exchange, 401, error("UNAUTHENTICATED", null));
        } catch (AuthorizationFailure failure) {
            send(exchange, 403, error("NOT_AUTHORIZED", null));
        } catch (LeadershipTransferJournal.JournalLookupFailure failure) {
            send(exchange, failure.reason() == LeadershipTransferJournal.JournalLookupFailure.Reason.ARCHIVED
                    ? 410 : 404, error(failure.reason().name(), null));
        } catch (TransferControlFailure failure) {
            int status = failure.reason() == TransferReason.BACKPRESSURE ? 429
                    : failure.reason() == TransferReason.CAPABILITY_NOT_AVAILABLE ? 503 : 409;
            send(exchange, status, error(failure.reason().name(), null));
        } catch (io.hyperraft.control.rebalance.plan.RebalancePlanFailure failure) {
            int status = switch (failure.reason()) {
                case NOT_FOUND -> 404;
                case PLAN_EXPIRED -> 410;
                case PLAN_STORE_FULL -> 429;
                case CAPABILITY_NOT_AVAILABLE, EVIDENCE_UNAVAILABLE, CONTROL_STOPPED -> 503;
                default -> 409;
            };
            var payload = new LinkedHashMap<>(error(failure.reason().name(), null));
            payload.put("retryable", false);
            if (failure.revision() != null) {
                payload.put("operationRevision", Long.toString(failure.revision()));
            }
            if (failure.conflict() != null) {
                payload.put("conflict", failure.conflict());
            }
            send(exchange, status, payload);
        } catch (io.hyperraft.control.node.ControlMetadataFailure failure) {
            send(exchange, 503, error("GOVERNANCE_STORE_UNAVAILABLE", null));
        } catch (ControlFailure failure) {
            var payload = new LinkedHashMap<>(error(failure.code().name(), null));
            String blocker = operationCatalog.visibleBlocker(principal, failure.blockingOperation());
            if (blocker != null) {
                payload.put("blockingOperationId", blocker);
            }
            send(exchange, status(failure.code()), payload);
        } catch (IllegalArgumentException failure) {
            send(exchange, 400, error("INVALID_REQUEST", null));
        } catch (RuntimeException failure) {
            // Keep credentials, request bodies and exception messages out of diagnostics.
            LOG.log(System.Logger.Level.ERROR, "Unhandled Admin API failure: type={0}, stack={1}, rejection={2}",
                    failure.getClass().getName(), Arrays.toString(failure.getStackTrace()),
                    failure instanceof io.hyperraft.control.rebalance.plan.GovernedRpcFailure rejected
                            ? rejected.status().name() + "/" + rejected.reason() : "N/A");
            send(exchange, 500, error("INTERNAL_ERROR", null));
        } finally {
            exchange.close();
        }
    }

    private ControlPrincipal authenticate(HttpExchange exchange) {
        List<String> headers = exchange.getRequestHeaders().get("Authorization");
        if (headers == null || headers.size() != 1
                || !headers.getFirst().startsWith("Bearer ")) {
            throw new Unauthenticated();
        }
        ControlPrincipal principal = authenticator.authenticate(
                headers.getFirst().substring("Bearer ".length()));
        if (principal == null) {
            throw new Unauthenticated();
        }
        return principal;
    }

    private RouteResult route(HttpExchange exchange, ControlPrincipal principal)
            throws IOException {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath().substring(ROOT.length());
        List<String> segments = Arrays.stream(path.split("/"))
                .filter(segment -> !segment.isEmpty()).map(AdminApiHandler::segment)
                .toList();
        if (segments.isEmpty()) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        Map<String, String> query = query(exchange);
        return switch (segments.getFirst()) {
            case "capabilities" -> {
                require(method, "GET");
                requireSize(segments, 1);
                if (replicaStateReads == null || !java.util.Set.of("groupId").containsAll(query.keySet())) {
                    throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
                }
                yield ok(replicaStateReads.capabilities(principal,
                        query.containsKey("groupId") ? new GroupId(query.get("groupId")) : null));
            }
            case "inventory" -> {
                if (inventoryReads == null) {
                    throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
                }
                yield ok(inventoryReads.read(method, segments, query, principal));
            }
            case "health" -> health(method, segments, principal);
            case "cluster" -> cluster(method, segments, principal);
            case "nodes" -> nodes(exchange, method, segments, query, principal);
            case "groups" -> groups(exchange, method, segments, query, principal);
            case "placement" -> placement(method, segments, query, principal);
            case "rebalance" -> {
                if (rebalancePlans == null) {
                    throw new io.hyperraft.control.rebalance.plan.RebalancePlanFailure(
                            io.hyperraft.control.rebalance.plan.RebalancePlanFailure.Reason.CAPABILITY_NOT_AVAILABLE);
                }
                var result = rebalancePlans.plans(method, segments, query,
                        method.equals("POST") ? body(exchange) : null,
                        method.equals("POST") ? idempotencyKey(exchange) : null, principal);
                yield new RouteResult(result.status(), result.body());
            }
            case "operations" -> operations(exchange, method, segments, query, principal);
            case "diagnostics" -> diagnostics(method, segments, principal);
            default -> throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        };
    }

    private RouteResult health(String method, List<String> path,
                               ControlPrincipal principal) {
        require(method, "GET");
        requireSize(path, 1);
        services.authorization().require(principal, Permission.CLUSTER_READ, cluster());
        return ok(Map.of("status", "SERVING", "clusterId",
                services.inventory().clusterId().value()));
    }

    private RouteResult cluster(String method, List<String> path,
                                ControlPrincipal principal) {
        require(method, "GET");
        requireSize(path, 1);
        services.authorization().require(principal, Permission.CLUSTER_READ, cluster());
        return ok(Map.of("clusterId", services.inventory().clusterId().value(),
                "nodeCount", services.inventory().nodes().size(),
                "groupCount", services.inventory().groups().size(),
                "operations", services.operations().count(principal, cluster(),
                        null, null),
                "health", "UNKNOWN"));
    }

    private RouteResult nodes(HttpExchange exchange, String method,
                              List<String> path, Map<String, String> query,
                              ControlPrincipal principal) {
        if (path.size() == 1 && method.equals("GET")) {
            services.authorization().require(principal, Permission.NODE_READ, cluster());
            List<String> all = services.inventory().nodes().stream()
                    .map(NodeId::value).sorted().toList();
            return ok(page(all, query));
        }
        if (path.size() < 2 || path.size() > 3) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        NodeId id = new NodeId(path.get(1));
        if (!services.inventory().nodes().contains(id)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        ControlResource.Node resource = new ControlResource.Node(
                services.inventory().clusterId(), id);
        if (path.size() == 2 && method.equals("GET")) {
            services.authorization().require(principal, Permission.NODE_READ, resource);
            var node = services.inventory().registry().nodes().get(id);
            List<io.hyperraft.control.rebalance.RebalanceObservation> hosted =
                    services.inventory().groups().stream()
                            .map(services.inventory()::observe)
                            .filter(group -> group.hostedNodes().contains(id)).toList();
            return ok(Map.of("nodeId", id.value(), "endpoint",
                    node.endpoint().host() + ":" + node.endpoint().port(),
                    "operationalState", services.inventory().intents().state(id).name(),
                    "health", "UNKNOWN", "hostedGroups", hosted.stream()
                            .map(group -> group.groupId().value()).toList(),
                    "voterCount", hosted.stream().filter(group ->
                            group.membership().configuration().voters().contains(id)).count(),
                    "learnerCount", hosted.stream().filter(group ->
                            group.membership().configuration().learners().contains(id)).count(),
                    "leaderCount", hosted.stream().filter(group ->
                            id.equals(group.leader())).count()));
        }
        if (path.size() == 3 && path.get(2).equals("drain")
                && method.equals("POST")) {
            if (rebalancePlans != null) {
                services.authorization().require(principal, Permission.NODE_DRAIN, resource);
                throw upgradeRequired();
            }
            return accepted(services.drains().drain(principal, id,
                    idempotencyKey(exchange)));
        }
        throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
    }

    private RouteResult groups(HttpExchange exchange, String method,
                               List<String> path, Map<String, String> query,
                               ControlPrincipal principal) throws IOException {
        if (path.size() == 3 && path.get(2).equals("state") && method.equals("GET")) {
            if (replicaStateReads == null) {
                throw new ControlFailure(ControlFailure.Code.TARGET_UNAVAILABLE);
            }
            return ok(replicaStateReads.read(new GroupId(path.get(1)), query, principal));
        }
        if (path.size() == 1 && method.equals("GET")) {
            services.authorization().require(principal, Permission.GROUP_READ, cluster());
            return ok(page(services.inventory().groups().stream()
                    .map(GroupId::value).toList(), query));
        }
        if (path.size() < 2 || path.size() > 3) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        GroupId groupId = new GroupId(path.get(1));
        if (!services.inventory().contains(groupId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        if (path.size() == 2 && method.equals("GET")) {
            Map<String, Object> detail = new LinkedHashMap<>(AdminApiViews.group(
                    services.groups().inspect(principal, groupId)));
            try {
                detail.put("snapshot", AdminApiViews.snapshot(
                        services.snapshots().inspect(principal, groupId)));
            } catch (ControlFailure failure) {
                detail.put("snapshot", null);
                detail.put("snapshotAvailability", failure.code().name());
            }
            return ok(detail);
        }
        if (path.size() == 3 && path.get(2).equals("snapshots")) {
            if (method.equals("GET")) {
                return ok(AdminApiViews.snapshot(
                        services.snapshots().inspect(principal, groupId)));
            }
            if (method.equals("POST")) {
                return accepted(services.snapshots().trigger(principal,
                        groupId, idempotencyKey(exchange)));
            }
        }
        if (path.size() == 3 && path.get(2).equals("membership")
                && method.equals("POST")) {
            if (rebalancePlans != null) {
                services.authorization().require(principal, Permission.MEMBERSHIP_CHANGE,
                        new ControlResource.Group(services.inventory().clusterId(), groupId));
                throw upgradeRequired();
            }
            JsonNode body = body(exchange);
            AdminCommand.ChangeMembership.Action action =
                    AdminCommand.ChangeMembership.Action.valueOf(
                            required(body, "action"));
            NodeId target = new NodeId(required(body, "target"));
            NodeId source = body.path("source").isMissingNode()
                    || body.path("source").isNull() ? null
                    : new NodeId(required(body, "source"));
            boolean retain = body.path("retainSourceAsLearner").asBoolean(false);
            return accepted(services.groups().changeMembership(principal,
                    groupId, new AdminCommand.ChangeMembership(action, target,
                            source, retain), idempotencyKey(exchange)));
        }
        if (path.size() == 3 && path.get(2).equals("leadership")
                && method.equals("POST")) {
            services.authorization().require(principal, Permission.LEADERSHIP_TRANSFER,
                    new ControlResource.Group(services.inventory().clusterId(), groupId));
            throw new TransferControlFailure(TransferReason.TRANSFER_API_UPGRADE_REQUIRED);
        }
        if (path.size() == 3 && path.get(2).equals("leadership-transfers")
                && method.equals("POST")) {
            requireLeadership();
            JsonNode input = body(exchange);
            exactFields(input, Set.of("target"));
            return new RouteResult(202, LeadershipApiViews.detail(leadership.prepare(principal,
                    groupId, new NodeId(required(input, "target")), idempotencyKey(exchange))));
        }
        if (path.size() == 3 && path.get(2).equals("rebalance")) {
            if (method.equals("GET")) {
                return ok(AdminApiViews.rebalance(
                        services.rebalance().inspect(principal, groupId)));
            }
            if (method.equals("POST")) {
                if (rebalancePlans != null) {
                    services.authorization().require(principal, Permission.REBALANCE_EXECUTE,
                            new ControlResource.Group(services.inventory().clusterId(), groupId));
                    throw upgradeRequired();
                }
                var preview = services.placement().preview(principal);
                var target = preview.targets().get(groupId);
                if (target == null) {
                    throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
                }
                return accepted(services.rebalance().execute(principal, target,
                        idempotencyKey(exchange)));
            }
        }
        throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
    }

    private RouteResult placement(String method, List<String> path,
                                  Map<String, String> query,
                                  ControlPrincipal principal) {
        require(method, "GET");
        if (path.size() != 2 || !path.get(1).equals("preview")) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        int offset = integer(query, "offset", 0);
        int limit = integer(query, "limit", 20);
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        GroupId groupId = query.containsKey("groupId")
                ? new GroupId(query.get("groupId")) : null;
        if (groupId != null && !services.inventory().contains(groupId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        return ok(AdminApiViews.placement(services.placement().preview(principal),
                offset, limit, groupId));
    }

    private RouteResult diagnostics(String method, List<String> path,
                                    ControlPrincipal principal) {
        require(method, "GET");
        if (path.size() != 3 || !path.get(1).equals("groups")) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        GroupId groupId = new GroupId(path.get(2));
        if (!services.inventory().contains(groupId)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        ControlResource.Group resource = new ControlResource.Group(
                services.inventory().clusterId(), groupId);
        services.authorization().require(principal, Permission.DIAGNOSTICS_READ,
                resource);
        return ok(AdminApiViews.group(services.groups().inspect(principal, groupId)));
    }

    private RouteResult operations(HttpExchange exchange, String method, List<String> path,
                                   Map<String, String> query,
                                   ControlPrincipal principal) throws IOException {
        if (path.size() == 1 && method.equals("GET")) {
            ControlResource scope = query.containsKey("nodeId")
                    ? new ControlResource.Node(services.inventory().clusterId(),
                            new NodeId(query.get("nodeId")))
                    : query.containsKey("groupId")
                    ? new ControlResource.Group(services.inventory().clusterId(),
                            new GroupId(query.get("groupId"))) : cluster();
            if (query.containsKey("nodeId") && query.containsKey("groupId")) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
            OperationType type = query.containsKey("type")
                    ? OperationType.valueOf(query.get("type")) : null;
            OperationStatus status = query.containsKey("status")
                    ? OperationStatus.valueOf(query.get("status")) : null;
            return ok(operationCatalog.page(principal, scope, type, status,
                    integer(query, "offset", 0), integer(query, "limit", 50)));
        }
        if (rebalancePlans != null && path.size() >= 2
                && rebalancePlans.contains(UUID.fromString(path.get(1)))) {
            boolean mutation = method.equals("POST") || method.equals("DELETE");
            if (method.equals("DELETE") && (!exchange.getRequestHeaders().containsKey("Idempotency-Key")
                    || !exchange.getRequestHeaders().containsKey("Content-Type"))) {
                throw upgradeRequired();
            }
            var result = rebalancePlans.operation(method, path, query, mutation ? body(exchange) : null,
                    mutation ? idempotencyKey(exchange) : null, principal);
            return new RouteResult(result.status(), result.body());
        }
        if (path.size() == 3 && Set.of("leadership", "execute-transfer", "leadership-recovery")
                .contains(path.get(2))) {
            requireLeadership();
            if (!query.isEmpty()) {
                throw new IllegalArgumentException("transfer query");
            }
            UUID id = UUID.fromString(path.get(1));
            return switch (path.get(2)) {
                case "leadership" -> {
                    require(method, "GET");
                    yield ok(LeadershipApiViews.detail(leadership.get(principal, id)));
                }
                case "execute-transfer" -> {
                    require(method, "POST");
                    exactFields(body(exchange), Set.of());
                    yield new RouteResult(202, LeadershipApiViews.detail(
                            leadership.execute(principal, id, idempotencyKey(exchange))));
                }
                default -> {
                    require(method, "POST");
                    JsonNode input = body(exchange);
                    exactFields(input, Set.of("mode", "expectedRevision"));
                    String revisionValue = input.has("expectedRevision")
                            ? required(input, "expectedRevision") : null;
                    if (revisionValue != null && !revisionValue.matches("[0-9]+")) {
                        throw new IllegalArgumentException("invalid revision");
                    }
                    Long revision = revisionValue == null ? null : Long.valueOf(revisionValue);
                    yield new RouteResult(202, LeadershipApiViews.detail(leadership.recover(principal, id,
                            TransferRecovery.Mode.valueOf(required(input, "mode")),
                            idempotencyKey(exchange), revision)));
                }
            };
        }
        if (path.size() == 3 && path.get(2).equals("events") && method.equals("GET")) {
            OperationId id = new OperationId(UUID.fromString(path.get(1)));
            return ok(AdminApiViews.history(leadership != null && leadership.contains(id.value())
                    ? leadership.history(principal, id.value()) : services.operations().history(principal, id)));
        }
        if (path.size() != 2) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
        OperationId id = new OperationId(UUID.fromString(path.get(1)));
        if (leadership != null && leadership.contains(id.value())) {
            if (method.equals("GET")) {
                return ok(LeadershipApiViews.detail(leadership.get(principal, id.value())));
            }
            if (method.equals("DELETE")) {
                return ok(LeadershipApiViews.detail(leadership.cancel(principal, id.value())));
            }
        }
        if (method.equals("GET")) {
            return ok(AdminApiViews.operation(services.operations().get(principal, id)));
        }
        if (method.equals("DELETE")) {
            return ok(AdminApiViews.operation(services.operations().cancel(principal, id)));
        }
        throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
    }

    private ControlResource.Cluster cluster() {
        return new ControlResource.Cluster(services.inventory().clusterId());
    }

    private static io.hyperraft.control.rebalance.plan.RebalancePlanFailure upgradeRequired() {
        return new io.hyperraft.control.rebalance.plan.RebalancePlanFailure(
                io.hyperraft.control.rebalance.plan.RebalancePlanFailure.Reason.UPGRADE_REQUIRED);
    }

    private void requireLeadership() {
        if (leadership == null) {
            throw new TransferControlFailure(TransferReason.CAPABILITY_NOT_AVAILABLE);
        }
    }

    private static void exactFields(JsonNode input, Set<String> allowed) {
        input.fieldNames().forEachRemaining(field -> {
            if (!allowed.contains(field)) {
                throw new IllegalArgumentException("unexpected transfer field");
            }
        });
    }

    private JsonNode body(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(java.util.Locale.ROOT)
                .startsWith("application/json")) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        byte[] raw = exchange.getRequestBody().readNBytes(MAX_BODY + 1);
        if (raw.length > MAX_BODY) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        try {
            JsonNode parsed = json.readTree(raw);
            if (parsed == null || !parsed.isObject()) {
                throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
            }
            return parsed;
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
    }

    private static String required(JsonNode body, String name) {
        JsonNode value = body.path(name);
        if (!value.isTextual() || value.textValue().isBlank()
                || value.textValue().length() > 256) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return value.textValue();
    }

    private static String idempotencyKey(HttpExchange exchange) {
        List<String> keys = exchange.getRequestHeaders().get("Idempotency-Key");
        if (keys == null || keys.size() != 1 || keys.getFirst().isBlank()
                || keys.getFirst().length() > 128) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return keys.getFirst();
    }

    private static Map<String, String> query(HttpExchange exchange) {
        String raw = exchange.getRequestURI().getRawQuery();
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
        return result;
    }

    private static String segment(String raw) {
        String decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        if (decoded.isBlank() || decoded.length() > 256 || decoded.contains("/")
                || decoded.contains("\\") || decoded.indexOf('\0') >= 0) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return decoded;
    }

    private static Map<String, Object> page(List<String> all,
                                             Map<String, String> query) {
        int offset = integer(query, "offset", 0);
        int limit = integer(query, "limit", 50);
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new ControlFailure(ControlFailure.Code.INVALID_REQUEST);
        }
        return Map.of("items", all.stream().skip(offset).limit(limit).toList(),
                "offset", offset, "limit", limit, "total", all.size());
    }

    private static int integer(Map<String, String> query, String key,
                               int defaultValue) {
        return query.containsKey(key) ? Integer.parseInt(query.get(key)) : defaultValue;
    }

    private static RouteResult accepted(OperationView operation) {
        return new RouteResult(202, AdminApiViews.operation(operation));
    }

    private static RouteResult ok(Object value) {
        return new RouteResult(200, value);
    }

    private static void require(String actual, String expected) {
        if (!expected.equals(actual)) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
    }

    private static void requireSize(List<String> path, int count) {
        if (path.size() != count) {
            throw new ControlFailure(ControlFailure.Code.NOT_FOUND);
        }
    }

    private static int status(ControlFailure.Code code) {
        return switch (code) {
            case INVALID_REQUEST -> 400;
            case NOT_FOUND -> 404;
            case NOT_LEADER, OPERATION_CONFLICT, VIEW_EXPIRED -> 409;
            case BACKPRESSURE -> 429;
            case TARGET_UNAVAILABLE, STOPPED -> 503;
            case TIMEOUT -> 504;
            case INDETERMINATE -> 409;
            case INTERNAL_ERROR -> 500;
        };
    }

    private static Map<String, Object> error(String code, String operationId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("message", code.replace('_', ' '));
        out.put("resource", null);
        out.put("operationId", operationId);
        out.put("retryable", Set.of("BACKPRESSURE", "TARGET_UNAVAILABLE",
                "TIMEOUT", "INDETERMINATE", "NOT_LEADER").contains(code));
        return out;
    }

    private void send(HttpExchange exchange, int status, Object payload)
            throws IOException {
        byte[] bytes = json.writeValueAsBytes(payload);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private record RouteResult(int status, Object body) {}

    private static final class Unauthenticated extends RuntimeException {}
}

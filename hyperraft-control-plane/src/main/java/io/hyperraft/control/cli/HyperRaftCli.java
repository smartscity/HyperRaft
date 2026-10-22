package io.hyperraft.control.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Thin machine-readable CLI for the versioned HTTPS Admin API.
 *
 * <p>It owns no Aeron endpoint or Raft logic. The bearer credential comes
 * only from {@code HYPERRAFT_ADMIN_KEY}; responses are printed as JSON and
 * HTTP status families map to stable exit codes.
 */
public final class HyperRaftCli {
    private static final ObjectMapper JSON = new ObjectMapper();

    private HyperRaftCli() {}

    public static void main(String[] args) {
        int code;
        try (HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build()) {
            code = run(args, System.getenv("HYPERRAFT_ADMIN_KEY"),
                    client, System.out, System.err);
        }
        System.exit(code);
    }

    /**
     * Runs one command and returns a stable process exit code.
     */
    public static int run(String[] args, String key, HttpClient client,
                          PrintStream out, PrintStream err) {
        return run(args, key, request -> client.send(request,
                HttpResponse.BodyHandlers.ofString()), out, err);
    }

    static int run(String[] args, String key, Sender sender,
                   PrintStream out, PrintStream err) {
        if (args.length < 2 || key == null || key.isBlank()) {
            err.println("Usage: HyperRaftCli https://host:port <command> ...; set HYPERRAFT_ADMIN_KEY");
            return 2;
        }
        try {
            URI base = URI.create(args[0]);
            if (!"https".equalsIgnoreCase(base.getScheme())
                    || base.getHost() == null || base.getUserInfo() != null
                    || base.getRawQuery() != null || base.getRawFragment() != null) {
                throw new IllegalArgumentException("HTTPS Admin URL required");
            }
            Command command = command(args);
            HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve(
                            "/api/v1/" + command.path()))
                    .timeout(Duration.ofSeconds(30))
                    .header("Authorization", "Bearer " + key)
                    .header("Accept", "application/json");
            if (command.key() != null) {
                request.header("Idempotency-Key", command.key());
            }
            if (command.body() != null) {
                request.header("Content-Type", "application/json");
            }
            request.method(command.method(), command.body() == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(command.body()));
            HttpResponse<String> response = sender.send(request.build());
            out.println(response.body());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return 0;
            }
            return switch (status) {
                case 400, 404, 410 -> 2;
                case 401, 403 -> 3;
                case 409 -> 4;
                case 429, 503, 504 -> 5;
                default -> 6;
            };
        } catch (IllegalArgumentException failure) {
            err.println("INVALID_REQUEST");
            return 2;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            err.println("INTERRUPTED");
            return 6;
        } catch (Exception failure) {
            err.println("TARGET_UNAVAILABLE");
            return 6;
        }
    }

    private static Command command(String[] args) throws Exception {
        String name = args[1];
        if (name.startsWith("rebalance-")) {
            var parsed = RebalanceCliCommand.parse(args);
            return new Command(parsed.method(), parsed.path(), parsed.key(), parsed.body());
        }
        return switch (name) {
            case "cluster" -> get(args, 2, "cluster");
            case "nodes" -> get(args, 2, "nodes");
            case "node" -> get(args, 3, "nodes/" + part(args[2]));
            case "groups" -> get(args, 2, "groups");
            case "group" -> get(args, 3, "groups/" + part(args[2]));
            case "snapshots" -> get(args, 3,
                    "groups/" + part(args[2]) + "/snapshots");
            case "placement" -> get(args, 2, "placement/preview");
            case "operations" -> get(args, 2, "operations");
            case "operation" -> get(args, 3, "operations/" + part(args[2]));
            case "cancel" -> mutation(args, 3, "DELETE",
                    "operations/" + part(args[2]), null, null);
            case "drain" -> mutation(args, 4, "POST",
                    "nodes/" + part(args[2]) + "/drain", args[3], null);
            case "snapshot" -> mutation(args, 4, "POST",
                    "groups/" + part(args[2]) + "/snapshots", args[3], null);
            case "rebalance" -> mutation(args, 4, "POST",
                    "groups/" + part(args[2]) + "/rebalance", args[3], null);
            case "leadership-prepare" -> mutation(args, 5, "POST",
                    "groups/" + part(args[2]) + "/leadership-transfers", args[4],
                    JSON.writeValueAsString(Map.of("target", part(args[3]))));
            case "leadership-execute" -> mutation(args, 4, "POST",
                    "operations/" + part(args[2]) + "/execute-transfer", args[3], "{}");
            case "leadership-state" -> get(args, 3,
                    "operations/" + part(args[2]) + "/leadership");
            case "leadership-recover" -> {
                if (args.length < 5) {
                    throw new IllegalArgumentException("recovery arguments");
                }
                var mode = io.hyperraft.control.leadership.TransferRecovery.Mode.valueOf(args[3]);
                Map<String, Object> body = new java.util.LinkedHashMap<>();
                body.put("mode", mode.name());
                int expected = 5;
                if (mode == io.hyperraft.control.leadership.TransferRecovery.Mode.REVALIDATE_TERM) {
                    expected = 7;
                    if (args.length != expected || !args[5].matches("[0-9]+")
                            || !args[6].equals("--accept-write-interruption")) {
                        throw new IllegalArgumentException("explicit write-impact acceptance and revision required");
                    }
                    body.put("expectedRevision", args[5]);
                }
                yield mutation(args, expected, "POST",
                        "operations/" + part(args[2]) + "/leadership-recovery", args[4],
                        JSON.writeValueAsString(body));
            }
            case "membership" -> {
                if (args.length != 6 && args.length != 8) {
                    throw new IllegalArgumentException("membership arguments");
                }
                Map<String, Object> body = new java.util.LinkedHashMap<>();
                body.put("action", part(args[3]));
                body.put("target", part(args[4]));
                if (args.length == 8) {
                    body.put("source", part(args[6]));
                    body.put("retainSourceAsLearner",
                            Boolean.parseBoolean(args[7]));
                }
                yield mutation(args, args.length, "POST",
                        "groups/" + part(args[2]) + "/membership", args[5],
                        JSON.writeValueAsString(body));
            }
            default -> throw new IllegalArgumentException("unknown command");
        };
    }

    private static Command get(String[] args, int expected, String path) {
        return mutation(args, expected, "GET", path, null, null);
    }

    private static Command mutation(String[] args, int expected, String method,
                                    String path, String key, String body) {
        if (args.length != expected || key != null
                && (key.isBlank() || key.length() > 128)) {
            throw new IllegalArgumentException("command arguments");
        }
        return new Command(method, path, key, body);
    }

    private static String part(String value) {
        if (!value.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new IllegalArgumentException("invalid resource ID");
        }
        return value;
    }

    private record Command(String method, String path, String key, String body) {}

    @FunctionalInterface
    interface Sender {
        HttpResponse<String> send(HttpRequest request) throws Exception;
    }
}

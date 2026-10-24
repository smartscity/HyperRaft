package io.hyperraft.control.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.control.rebalance.plan.RebalanceAttempt;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/**
 * Parses one explicit S2 HTTP command without planning, polling or resending mutations.
 */
record RebalanceCliCommand(String method, String path, String key, String body) {
    private static final ObjectMapper JSON = new ObjectMapper();

    static RebalanceCliCommand parse(String[] args) throws Exception {
        return switch (args[1]) {
            case "rebalance-preview" -> {
                length(args, 4);
                byte[] bytes;
                try (var input = Files.newInputStream(Path.of(args[2]))) {
                    bytes = input.readNBytes(16 * 1024 + 1);
                }
                if (bytes.length > 16 * 1024) {
                    throw new IllegalArgumentException("preview request exceeds HTTP bound");
                }
                var body = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes)).toString();
                yield new RebalanceCliCommand("POST", "rebalance/plans", key(args[3]), body);
            }
            case "rebalance-plan" -> {
                length(args, 3);
                yield new RebalanceCliCommand("GET", "rebalance/plans/" + uuid(args[2]), null, null);
            }
            case "rebalance-plan-groups", "rebalance-plan-nodes" -> {
                length(args, 5);
                long limit = Long.parseLong(decimal(args[4]));
                if (limit < 1 || limit > 100) {
                    throw new IllegalArgumentException("page limit must be in 1..100");
                }
                yield new RebalanceCliCommand("GET", "rebalance/plans/" + uuid(args[2])
                        + (args[1].endsWith("groups") ? "/groups" : "/nodes")
                        + "?offset=" + decimal(args[3]) + "&limit=" + limit, null, null);
            }
            case "rebalance-execute" -> {
                length(args, 6);
                if (!args[4].matches("[0-9a-f]{64}")) {
                    throw new IllegalArgumentException("invalid plan digest");
                }
                yield new RebalanceCliCommand("POST", "rebalance/plans/" + uuid(args[2]) + "/execute",
                        key(args[5]), JSON.writeValueAsString(Map.of("planRevision", decimal(args[3]), "digest", args[4])));
            }
            case "rebalance-recover" -> {
                length(args, 6);
                var mode = RebalanceAttempt.Mode.valueOf(args[3]);
                if (mode == RebalanceAttempt.Mode.EXECUTE) {
                    throw new IllegalArgumentException("use the bound execute command");
                }
                yield new RebalanceCliCommand("POST", "operations/" + uuid(args[2]) + "/rebalance-recovery",
                        key(args[5]), JSON.writeValueAsString(Map.of("action", mode.name(),
                        "expectedOperationRevision", decimal(args[4]))));
            }
            case "rebalance-cancel" -> {
                length(args, 5);
                yield new RebalanceCliCommand("DELETE", "operations/" + uuid(args[2]), key(args[4]),
                        JSON.writeValueAsString(Map.of("expectedOperationRevision", decimal(args[3]))));
            }
            default -> throw new IllegalArgumentException("unknown Rebalance command");
        };
    }

    private static void length(String[] args, int count) {
        if (args.length != count) {
            throw new IllegalArgumentException("Rebalance command arguments");
        }
    }

    private static String uuid(String value) {
        if (!UUID.fromString(value).toString().equals(value)) {
            throw new IllegalArgumentException("noncanonical UUID");
        }
        return value;
    }

    private static String decimal(String value) {
        if (!value.matches("0|[1-9][0-9]{0,18}") || Long.parseLong(value) < 0) {
            throw new IllegalArgumentException("invalid revision or count");
        }
        return value;
    }

    private static String key(String value) {
        if (value.isBlank() || value.length() > 128 || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid Idempotency-Key");
        }
        return value;
    }
}

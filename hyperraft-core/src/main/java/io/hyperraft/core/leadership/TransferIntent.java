package io.hyperraft.core.leadership;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Fixes the requested target and purpose before a source allocates a sequence.
 *
 * <p>The recovery attempt is present only for the explicitly requested
 * revalidation of an unresolved parent operation.
 */
public record TransferIntent(UUID operationId, NodeId targetNodeId,
                             ReplicaIncarnation targetIncarnation, String inputDigest,
                             TransferPurpose purpose, UUID recoveryAttemptId) {
    public TransferIntent {
        Objects.requireNonNull(operationId, "operationId");
        Objects.requireNonNull(targetNodeId, "targetNodeId");
        Objects.requireNonNull(targetIncarnation, "targetIncarnation");
        Objects.requireNonNull(purpose, "purpose");
        if (inputDigest == null || !inputDigest.matches("[0-9a-f]{64}")
                || (purpose == TransferPurpose.REVALIDATE_TERM) != (recoveryAttemptId != null)) {
            throw new IllegalArgumentException("invalid transfer intent");
        }
    }

    /**
     * Computes the canonical transfer-v1 digest used by both preparing endpoints.
     */
    public static String digest(ClusterId cluster, GroupId group, NodeId target,
                                TransferPurpose purpose) {
        Objects.requireNonNull(purpose, "purpose");
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.write("hyperraft-transfer-v1".getBytes(StandardCharsets.UTF_8));
            text(out, cluster.value());
            text(out, group.value());
            text(out, target.value());
            out.writeByte(purpose == TransferPurpose.TRANSFER ? 1 : 2);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("transfer digest unavailable", impossible);
        }
    }

    private static void text(DataOutputStream out, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length == 0 || bytes.length > 1024) {
            throw new IllegalArgumentException("transfer identity length");
        }
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}

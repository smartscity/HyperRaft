package io.hyperraft.core.membership.model;

import io.hyperraft.core.identity.NodeId;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

/**
 * Computes the membership-v1 identity of an effective configuration.
 *
 * <p>The configuration index participates in the digest, so changing members
 * away and back does not restore an earlier configuration identity.
 */
public final class MembershipDigest {
    private MembershipDigest() {}

    public static String of(GroupMembership membership) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.write("hyperraft-membership-v1".getBytes(StandardCharsets.UTF_8));
            boolean joint = membership.configuration() instanceof JointMembership;
            out.writeByte(joint ? 2 : 1);
            out.writeLong(membership.configurationLogIndex());
            if (membership.configuration() instanceof JointMembership transition) {
                nodes(out, transition.previous().voters());
                nodes(out, transition.next().voters());
                nodes(out, transition.previous().learners());
                nodes(out, transition.next().learners());
            } else {
                nodes(out, Set.of());
                nodes(out, membership.configuration().voters());
                nodes(out, Set.of());
                nodes(out, membership.configuration().learners());
            }
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("membership digest unavailable", impossible);
        }
    }

    private static void nodes(DataOutputStream out, Set<NodeId> nodes) throws IOException {
        var sorted = nodes.stream().map(node -> node.value().getBytes(StandardCharsets.UTF_8))
                .sorted(Arrays::compareUnsigned).toList();
        out.writeInt(sorted.size());
        for (byte[] node : sorted) {
            out.writeInt(node.length);
            out.write(node);
        }
    }
}

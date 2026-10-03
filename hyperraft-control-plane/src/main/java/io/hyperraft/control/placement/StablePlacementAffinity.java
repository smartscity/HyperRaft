package io.hyperraft.control.placement;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.Map;

/**
 * Stable SHA-256 Group/Node affinity used only after placement priorities tie.
 *
 * <p>The digest is call-local and its first unsigned 64 bits are compared.
 * NodeId lexical ordering resolves the remaining collision case.
 */
final class StablePlacementAffinity {
    private final MessageDigest digest;

    StablePlacementAffinity() {
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable", failure);
        }
    }

    Map<NodeId, Long> forGroup(GroupId groupId, Iterable<PlacementNode> nodes) {
        Map<NodeId, Long> affinity = new HashMap<>();
        byte[] group = groupId.value().getBytes(StandardCharsets.UTF_8);
        for (PlacementNode node : nodes) {
            digest.reset();
            digest.update(group);
            digest.update((byte) 0);
            digest.update(node.nodeId().value().getBytes(StandardCharsets.UTF_8));
            affinity.put(node.nodeId(), ByteBuffer.wrap(digest.digest()).getLong());
        }
        return affinity;
    }
}

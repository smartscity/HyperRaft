package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Checks deterministic membership persistence and corruption rejection. */
class ConfigurationCodecTest {
    private final ConfigurationCodec codec = new ConfigurationCodec();

    @Test
    void stableAndJointRoundTripWithDeterministicOrder() {
        NodeId a = new NodeId("A");
        NodeId b = new NodeId("B");
        NodeId c = new NodeId("C");
        MembershipConfiguration first = new StableMembership(
                new GroupMembershipConfig(Set.of(c, a, b), Set.of()));
        MembershipConfiguration reordered = new StableMembership(
                new GroupMembershipConfig(Set.of(b, c, a), Set.of()));
        assertArrayEquals(codec.encode(first), codec.encode(reordered));
        assertEquals(first, codec.decode(codec.encode(first)));
        MembershipConfiguration joint = new JointMembership(
                new GroupMembershipConfig(Set.of(a, b, c), Set.of()),
                new GroupMembershipConfig(Set.of(a, b), Set.of(c)));
        assertEquals(joint, codec.decode(codec.encode(joint)));
    }

    @Test
    void checksumAndUnknownVersionFailClosed() {
        byte[] encoded = codec.encode(new StableMembership(
                GroupMembershipConfig.voters(Set.of(new NodeId("A")))));
        encoded[4] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(encoded));
        byte[] version = codec.encode(new StableMembership(
                GroupMembershipConfig.voters(Set.of(new NodeId("A")))));
        version[0] = 2;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(version));
    }

    @Test
    void checksummedDuplicateCrossRoleAndZeroVoterInputsFailClosed() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(stableBytes(java.util.List.of("A", "A"), java.util.List.of())));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(stableBytes(java.util.List.of("A"), java.util.List.of("A"))));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(stableBytes(java.util.List.of(), java.util.List.of("A"))));
    }

    private static byte[] stableBytes(java.util.List<String> voters, java.util.List<String> learners)
            throws java.io.IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        var output = new java.io.DataOutputStream(bytes);
        output.writeByte(1);
        output.writeByte(1);
        for (var identities : java.util.List.of(voters, learners)) {
            output.writeShort(identities.size());
            for (String identity : identities) {
                byte[] value = identity.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                output.writeShort(value.length);
                output.write(value);
            }
        }
        var checksum = new java.util.zip.CRC32();
        checksum.update(bytes.toByteArray());
        output.writeInt((int) checksum.getValue());
        return bytes.toByteArray();
    }
}

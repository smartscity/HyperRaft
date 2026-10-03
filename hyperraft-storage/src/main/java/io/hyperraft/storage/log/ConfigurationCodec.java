package io.hyperraft.storage.log;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Deterministic, bounded binary encoding of one effective Raft configuration.
 *
 * <p>Storage uses this for internal configuration log entries. Snapshot metadata
 * reuses the same bytes, so the schema has one owner. Malformed or unknown
 * versions fail closed before any effective membership changes.
 */
public final class ConfigurationCodec {
    private static final byte VERSION = 1;
    private static final byte STABLE = 1;
    private static final byte JOINT = 2;
    private static final int MAX_MEMBERS = 256;
    private static final int MAX_NAME_BYTES = 256;
    public static final int MAX_BYTES = 8 * 1024;

    /**
     * Encodes sorted voter and learner identities with a trailing CRC32.
     */
    public byte[] encode(MembershipConfiguration configuration) {
        ByteBuffer out = ByteBuffer.allocate(MAX_BYTES).order(ByteOrder.BIG_ENDIAN);
        out.put(VERSION);
        if (configuration instanceof StableMembership stable) {
            out.put(STABLE);
            writeConfig(out, stable.members());
        } else if (configuration instanceof JointMembership joint) {
            out.put(JOINT);
            writeConfig(out, joint.previous());
            writeConfig(out, joint.next());
        } else {
            throw new IllegalArgumentException("unsupported membership configuration");
        }
        if (out.position() > MAX_BYTES - Integer.BYTES) {
            throw new IllegalArgumentException("configuration entry too large");
        }
        CRC32 checksum = new CRC32();
        checksum.update(out.array(), 0, out.position());
        out.putInt((int) checksum.getValue());
        byte[] encoded = new byte[out.position()];
        out.rewind();
        out.get(encoded);
        return encoded;
    }

    /**
     * Decodes and validates a complete configuration entry or Snapshot field.
     */
    public MembershipConfiguration decode(byte[] encoded) {
        if (encoded == null || encoded.length < 12 || encoded.length > MAX_BYTES) {
            throw new IllegalArgumentException("invalid configuration payload length");
        }
        CRC32 checksum = new CRC32();
        checksum.update(encoded, 0, encoded.length - Integer.BYTES);
        ByteBuffer in = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN);
        try {
            if (in.get() != VERSION) {
                throw new IllegalArgumentException("unsupported configuration version");
            }
            byte mode = in.get();
            MembershipConfiguration result = switch (mode) {
                case STABLE -> new StableMembership(readConfig(in));
                case JOINT -> new JointMembership(readConfig(in), readConfig(in));
                default -> throw new IllegalArgumentException("invalid configuration mode");
            };
            if (in.remaining() != Integer.BYTES
                    || Integer.toUnsignedLong(in.getInt()) != checksum.getValue()) {
                throw new IllegalArgumentException("configuration checksum or trailing bytes");
            }
            return result;
        } catch (java.nio.BufferUnderflowException | CharacterCodingException failure) {
            throw new IllegalArgumentException("truncated or malformed configuration", failure);
        }
    }

    private void writeConfig(ByteBuffer out, GroupMembershipConfig config) {
        writeMembers(out, config.voters());
        writeMembers(out, config.learners());
    }

    private void writeMembers(ByteBuffer out, Set<NodeId> members) {
        if (members.size() > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Group members");
        }
        if (out.remaining() < Short.BYTES + Integer.BYTES) {
            throw new IllegalArgumentException("configuration entry too large");
        }
        out.putShort((short) members.size());
        for (NodeId member : members.stream().sorted(
                java.util.Comparator.comparing(NodeId::value)).toList()) {
            byte[] encoded = member.value().getBytes(StandardCharsets.UTF_8);
            if (encoded.length < 1 || encoded.length > MAX_NAME_BYTES
                    || out.remaining() < Short.BYTES + encoded.length + Integer.BYTES) {
                throw new IllegalArgumentException("configuration member identity too large");
            }
            out.putShort((short) encoded.length).put(encoded);
        }
    }

    private GroupMembershipConfig readConfig(ByteBuffer in) throws CharacterCodingException {
        Set<NodeId> voters = readMembers(in);
        Set<NodeId> learners = readMembers(in);
        return new GroupMembershipConfig(voters, learners);
    }

    private Set<NodeId> readMembers(ByteBuffer in) throws CharacterCodingException {
        int count = Short.toUnsignedInt(in.getShort());
        if (count > MAX_MEMBERS) {
            throw new IllegalArgumentException("too many Group members");
        }
        List<NodeId> ordered = new ArrayList<>(count);
        String previous = null;
        for (int position = 0; position < count; position++) {
            int length = Short.toUnsignedInt(in.getShort());
            if (length < 1 || length > MAX_NAME_BYTES || length > in.remaining() - Integer.BYTES) {
                throw new IllegalArgumentException("invalid member identity length");
            }
            byte[] raw = new byte[length];
            in.get(raw);
            String value = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(raw)).toString();
            if (previous != null && previous.compareTo(value) >= 0) {
                throw new IllegalArgumentException("unordered or duplicate member identity");
            }
            ordered.add(new NodeId(value));
            previous = value;
        }
        return Set.copyOf(new HashSet<>(ordered));
    }
}

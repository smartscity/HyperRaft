package io.hyperraft.runtime.peer;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.protocol.InstallSnapshotChunk;
import io.hyperraft.core.protocol.InstallSnapshotResult;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Versioned bounded wire format for InstallSnapshot chunks and acknowledgements.
 */
public final class SnapshotPeerCodec {
    private static final byte VERSION = 2;
    private static final ConfigurationCodec CONFIGURATIONS = new ConfigurationCodec();

    private SnapshotPeerCodec() {}

    public static byte[] encode(InstallSnapshotChunk chunk) {
        byte[] leader = ProtocolText.encode(chunk.leaderId().value());
        byte[] group = ProtocolText.encode(chunk.snapshot().groupId().value());
        byte[] payload = chunk.data();
        GroupMembership membership = chunk.membership();
        byte[] configuration = membership == null
                ? new byte[0] : CONFIGURATIONS.encode(membership.configuration());
        int extension = membership == null ? 0 : Long.BYTES + Integer.BYTES + configuration.length;
        int size = 1 + 8 * 5 + 4 * 3 + 64 + 1 + leader.length + group.length
                + payload.length + extension;
        if (size > PeerProtocolCodec.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Snapshot chunk wire size");
        }
        ByteBuffer out = BinaryWriter.allocate(size);
        out.put(membership == null ? (byte) 1 : VERSION).putLong(chunk.term());
        BinaryWriter.putBytes(out, leader);
        BinaryWriter.putBytes(out, group);
        out.put(chunk.snapshot().snapshotId().value().getBytes(StandardCharsets.US_ASCII));
        out.putLong(chunk.snapshot().lastIncludedIndex())
                .putLong(chunk.snapshot().lastIncludedTerm())
                .putLong(chunk.payloadLength()).putLong(chunk.offset());
        if (membership != null) {
            out.putLong(membership.configurationLogIndex());
            BinaryWriter.putBytes(out, configuration);
        }
        BinaryWriter.putBytes(out, payload);
        out.put((byte) (chunk.done() ? 1 : 0));
        return out.array();
    }

    public static InstallSnapshotChunk chunk(byte[] encoded) {
        ByteBuffer in = BinaryReader.wrap(encoded, PeerProtocolCodec.MAX_PAYLOAD_BYTES);
        try {
            byte version = in.get();
            if (version != 1 && version != VERSION) {
                throw new IllegalArgumentException("InstallSnapshot wire version");
            }
            long term = in.getLong();
            NodeId leader = new NodeId(ProtocolText.read(in));
            GroupId group = new GroupId(ProtocolText.read(in));
            byte[] id = new byte[64];
            in.get(id);
            Snapshot snapshot = new Snapshot(
                    new SnapshotId(new String(id, StandardCharsets.US_ASCII)),
                    group, in.getLong(), in.getLong());
            long length = in.getLong();
            long offset = in.getLong();
            GroupMembership membership = null;
            if (version == VERSION) {
                long configurationIndex = in.getLong();
                byte[] encodedConfiguration =
                        BinaryReader.readBytes(in, ConfigurationCodec.MAX_BYTES);
                MembershipConfiguration configuration =
                        CONFIGURATIONS.decode(encodedConfiguration);
                membership = new GroupMembership(configuration, configurationIndex);
            }
            byte[] data = BinaryReader.readBytes(in, InstallSnapshotChunk.MAX_DATA_BYTES);
            boolean done = BinaryReader.readBoolean(in);
            BinaryReader.requireEnd(in);
            return new InstallSnapshotChunk(term, leader, snapshot, length, offset, data,
                    done, membership);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated InstallSnapshot chunk", failure);
        }
    }

    public static byte[] encode(InstallSnapshotResult result) {
        ByteBuffer out = BinaryWriter.allocate(1 + 8 * 3 + 64 + 1);
        out.put(VERSION).putLong(result.term());
        out.put(result.snapshotId().value().getBytes(StandardCharsets.US_ASCII));
        out.putLong(result.expectedOffset()).putLong(result.installedIndex());
        out.put((byte) (result.status().ordinal() + 1));
        return out.array();
    }

    public static InstallSnapshotResult result(byte[] encoded) {
        ByteBuffer in = BinaryReader.wrap(encoded, PeerProtocolCodec.MAX_PAYLOAD_BYTES);
        try {
            requireVersion(in);
            long term = in.getLong();
            byte[] id = new byte[64];
            in.get(id);
            long offset = in.getLong();
            long installed = in.getLong();
            int code = Byte.toUnsignedInt(in.get());
            BinaryReader.requireEnd(in);
            var statuses = InstallSnapshotResult.Status.values();
            if (code < 1 || code > statuses.length) {
                throw new IllegalArgumentException("InstallSnapshot result status");
            }
            return new InstallSnapshotResult(term,
                    new SnapshotId(new String(id, StandardCharsets.US_ASCII)),
                    offset, installed, statuses[code - 1]);
        } catch (BufferUnderflowException failure) {
            throw new IllegalArgumentException("truncated InstallSnapshot result", failure);
        }
    }

    private static void requireVersion(ByteBuffer in) {
        byte version = in.get();
        if (version != 1 && version != VERSION) {
            throw new IllegalArgumentException("InstallSnapshot wire version");
        }
    }
}

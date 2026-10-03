package io.hyperraft.storage.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.storage.snapshot.SnapshotFailure.Reason;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * Versioned binary manifest and current-pointer integrity checks.
 */
final class SnapshotManifestCodec {
    private static final int MANIFEST_MAGIC = 0x4852534e;
    private static final int POINTER_MAGIC = 0x48525350;
    private static final int VERSION = 1;
    static final int MAX_MANIFEST_BYTES = 2048;
    static final int MAX_POINTER_BYTES = 256;

    byte[] manifest(SnapshotDescriptor descriptor) {
        byte[] group = descriptor.snapshot().groupId().value().getBytes(StandardCharsets.UTF_8);
        if (group.length > 1024) {
            throw new IllegalArgumentException("Group identity too long");
        }
        byte[] id = descriptor.snapshot().snapshotId().value().getBytes(StandardCharsets.US_ASCII);
        ByteBuffer out = ByteBuffer.allocate(4 + 4 + 8 * 3 + 4 + group.length + id.length + 4)
                .order(ByteOrder.BIG_ENDIAN);
        out.putInt(MANIFEST_MAGIC).putInt(VERSION)
                .putLong(descriptor.snapshot().lastIncludedIndex())
                .putLong(descriptor.snapshot().lastIncludedTerm())
                .putLong(descriptor.payloadLength())
                .putInt(group.length).put(group).put(id);
        checksum(out);
        return out.array();
    }

    SnapshotDescriptor readManifest(byte[] raw) {
        if (raw.length < 104 || raw.length > MAX_MANIFEST_BYTES) {
            throw corrupt("manifest length");
        }
        verify(raw);
        ByteBuffer in = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        if (in.getInt() != MANIFEST_MAGIC) {
            throw corrupt("manifest magic");
        }
        int version = in.getInt();
        if (version != VERSION) {
            throw new SnapshotFailure(Reason.UNSUPPORTED_VERSION, "snapshot manifest version " + version);
        }
        long index = in.getLong();
        long term = in.getLong();
        long length = in.getLong();
        int groupLength = in.getInt();
        if (groupLength < 1 || groupLength > 1024 || in.remaining() != groupLength + 64 + 4) {
            throw corrupt("manifest identity length");
        }
        byte[] group = new byte[groupLength];
        byte[] id = new byte[64];
        in.get(group).get(id);
        try {
            return new SnapshotDescriptor(
                    new Snapshot(new SnapshotId(new String(id, StandardCharsets.US_ASCII)),
                            new GroupId(new String(group, StandardCharsets.UTF_8)), index, term),
                    length);
        } catch (IllegalArgumentException failure) {
            throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "invalid manifest fields", failure);
        }
    }

    byte[] pointer(String generation) {
        byte[] name = generation.getBytes(StandardCharsets.US_ASCII);
        if (!validGeneration(generation)) {
            throw new IllegalArgumentException("invalid snapshot generation");
        }
        ByteBuffer out = ByteBuffer.allocate(4 + 4 + 4 + name.length + 4)
                .order(ByteOrder.BIG_ENDIAN);
        out.putInt(POINTER_MAGIC).putInt(VERSION).putInt(name.length).put(name);
        checksum(out);
        return out.array();
    }

    String readPointer(byte[] raw) {
        if (raw.length < 16 || raw.length > MAX_POINTER_BYTES) {
            throw corrupt("snapshot pointer length");
        }
        verify(raw);
        ByteBuffer in = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        if (in.getInt() != POINTER_MAGIC) {
            throw corrupt("snapshot pointer magic");
        }
        int version = in.getInt();
        if (version != VERSION) {
            throw new SnapshotFailure(Reason.UNSUPPORTED_VERSION, "snapshot pointer version " + version);
        }
        int length = in.getInt();
        if (length < 1 || length != in.remaining() - 4) {
            throw corrupt("snapshot pointer name length");
        }
        byte[] name = new byte[length];
        in.get(name);
        String generation = new String(name, StandardCharsets.US_ASCII);
        if (!validGeneration(generation)) {
            throw corrupt("snapshot pointer generation");
        }
        return generation;
    }

    private boolean validGeneration(String generation) {
        return generation.matches("snap-[1-9][0-9]*-[0-9a-f]{64}");
    }

    private void checksum(ByteBuffer out) {
        CRC32 crc = new CRC32();
        crc.update(out.array(), 0, out.position());
        out.putInt((int) crc.getValue());
    }

    private void verify(byte[] raw) {
        CRC32 crc = new CRC32();
        crc.update(raw, 0, raw.length - 4);
        int stored = ByteBuffer.wrap(raw, raw.length - 4, 4).getInt();
        if (Integer.toUnsignedLong(stored) != crc.getValue()) {
            throw corrupt("snapshot checksum");
        }
    }

    private SnapshotFailure corrupt(String detail) {
        return new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, detail);
    }
}

package io.hyperraft.runtime.peer;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import io.hyperraft.core.protocol.TimeoutNow;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;
import io.hyperraft.transport.codec.ProtocolText;
import io.hyperraft.transport.peer.PeerProtocolCodec;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public final class RaftPeerCodec {
    private static final byte REPLICATION_VERSION = 3;
    private static final int MAX_ENTRY_BYTES = 32 * 1024;

    private RaftPeerCodec() {}

    public static byte[] encode(Vote vote) {
        byte[] candidate = idBytes(vote.candidateId());
        ByteBuffer bytes = BinaryWriter.allocate(1 + 8 * 3 + 4 + candidate.length);
        bytes.put((byte) (vote.phase() == VotePhase.PRE_VOTE ? 1 : 2));
        bytes.putLong(vote.term()).putLong(vote.lastLogIndex()).putLong(vote.lastLogTerm());
        bytes.putInt(candidate.length).put(candidate);
        return bytes.array();
    }

    public static Vote vote(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            int phaseCode = Byte.toUnsignedInt(bytes.get());
            VotePhase phase =
                    switch (phaseCode) {
                        case 1 -> VotePhase.PRE_VOTE;
                        case 2 -> VotePhase.ELECTION;
                        default -> throw new IllegalArgumentException("vote phase");
                    };
            long term = bytes.getLong();
            long lastLogIndex = bytes.getLong();
            long lastLogTerm = bytes.getLong();
            NodeId candidate = readId(bytes);
            BinaryReader.requireEnd(bytes);
            return new Vote(term, candidate, lastLogIndex, lastLogTerm, phase);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated Vote", exception);
        }
    }

    public static byte[] encode(VoteResult result) {
        return BinaryWriter.allocate(9)
                .putLong(result.term())
                .put((byte) (result.granted() ? 1 : 0))
                .array();
    }

    public static VoteResult voteResult(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            long term = bytes.getLong();
            boolean granted = BinaryReader.readBoolean(bytes);
            BinaryReader.requireEnd(bytes);
            return new VoteResult(term, granted);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated VoteResult", exception);
        }
    }

    /**
     * Selects the stateless replication encoder at channel construction.
     * Each invocation returns its own array with the existing wire layout.
     */
    public static Function<Replication, byte[]> replicationEncoder() {
        return Boolean.getBoolean("hyperraft.experimental.compactEncoding")
                ? request -> encode(request, EntryPayload.DIRECT) : RaftPeerCodec::encode;
    }

    public static byte[] encode(Replication replication) {
        return encode(replication, EntryPayload.DEFENSIVE);
    }

    /**
     * Encodes a negotiated contiguous DATA run. Keep the original v3 size
     * limit so any retry can always be sent to a legacy peer.
     */
    public static byte[] encodeRun(Replication request) {
        var entries = request.entries();
        if (entries.isEmpty() || entries.size() > 128) {
            return encode(request, EntryPayload.DIRECT);
        }
        long term = entries.getFirst().term();
        for (LogEntry entry : entries) {
            if (entry.kind() != LogEntryKind.DATA || entry.term() != term) {
                return encode(request, EntryPayload.DIRECT);
            }
        }
        return encode(request, EntryPayload.DIRECT, true);
    }

    private static byte[] encode(Replication replication, EntryPayload access) {
        return encode(replication, access, false);
    }

    private static byte[] encode(Replication replication, EntryPayload access, boolean run) {
        byte[] leader = idBytes(replication.leaderId());
        int size = 1 + 8 * 4 + 4 * 2 + leader.length;
        for (LogEntry entry : replication.entries()) {
            int length = access.length(entry);
            if (length > MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("LogEntry payload too large");
            }
            size = Math.addExact(size, 8 * 2 + 1 + 4 + length);
        }
        if (size > PeerProtocolCodec.MAX_PAYLOAD_BYTES) {
            throw new IllegalArgumentException("Replication payload too large");
        }
        if (run) {
            size -= replication.entries().size() * 16 - 8;
        }
        ByteBuffer bytes = BinaryWriter.allocate(size);
        bytes.put(run ? (byte) 4 : REPLICATION_VERSION)
                .putLong(replication.term())
                .putLong(replication.prevLogIndex());
        bytes.putLong(replication.prevLogTerm()).putLong(replication.leaderCommit());
        bytes.putInt(leader.length).put(leader);
        bytes.putInt(replication.entries().size());
        if (run) {
            bytes.putLong(replication.entries().getFirst().term());
        }
        for (LogEntry entry : replication.entries()) {
            if (!run) {
                bytes.putLong(entry.index()).putLong(entry.term());
            }
            bytes.put((byte) switch (entry.kind()) {
                        case DATA -> 1;
                        case NO_OP -> 2;
                        case CONFIGURATION -> 3;
                    });
            access.write(bytes, entry);
        }
        return bytes.array();
    }

    /**
     * The body has one exact-sized heap buffer. Direct writes can copy to
     * its private array after the complete size check, without a scratch
     * array or an externally supplied buffer implementation.
     */
    private enum EntryPayload {
        DEFENSIVE {
            @Override
            int length(LogEntry entry) {
                return entry.payload().length;
            }

            @Override
            void write(ByteBuffer target, LogEntry entry) {
                BinaryWriter.putBytes(target, entry.payload());
            }
        },
        DIRECT {
            @Override
            int length(LogEntry entry) {
                return entry.payloadLength();
            }

            @Override
            void write(ByteBuffer target, LogEntry entry) {
                int length = entry.payloadLength();
                target.putInt(length);
                int offset = target.position();
                entry.copyPayloadTo(target.array(), target.arrayOffset() + offset);
                target.position(offset + length);
            }
        };

        abstract int length(LogEntry entry);

        abstract void write(ByteBuffer target, LogEntry entry);
    }

    public static Replication replication(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            byte version = bytes.get();
            boolean run = version == 4 && Boolean.getBoolean("hyperraft.experimental.compactRun");
            if (version != 2 && version != REPLICATION_VERSION && !run) {
                throw new IllegalArgumentException("Replication version");
            }
            long term = bytes.getLong();
            long prevLogIndex = bytes.getLong();
            long prevLogTerm = bytes.getLong();
            long leaderCommit = bytes.getLong();
            NodeId leaderId = readId(bytes);
            int count = bytes.getInt();
            if (count < 0 || count > 128) {
                throw new IllegalArgumentException("Replication entry count");
            }
            if (run && (count == 0 || prevLogIndex > Long.MAX_VALUE - count
                    || payload.length + count * 16 - 8 > PeerProtocolCodec.MAX_PAYLOAD_BYTES)) {
                throw new IllegalArgumentException("invalid data run");
            }
            long sharedTerm = run ? bytes.getLong() : 0;
            List<LogEntry> entries = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                long logIndex = run ? prevLogIndex + index + 1 : bytes.getLong();
                long logTerm = run ? sharedTerm : bytes.getLong();
                LogEntryKind kind =
                        switch (bytes.get()) {
                            case 1 -> LogEntryKind.DATA;
                            case 2 -> LogEntryKind.NO_OP;
                            case 3 -> {
                                if (version < 3) {
                                    throw new IllegalArgumentException("configuration requires v3");
                                }
                                yield LogEntryKind.CONFIGURATION;
                            }
                            default -> throw new IllegalArgumentException("LogEntry kind");
                        };
                if (run && kind != LogEntryKind.DATA) {
                    throw new IllegalArgumentException("non-data run");
                }
                byte[] entryPayload = BinaryReader.readBytes(bytes, MAX_ENTRY_BYTES);
                entries.add(new LogEntry(logIndex, logTerm, kind, entryPayload));
            }
            BinaryReader.requireEnd(bytes);
            return new Replication(
                    term, leaderId, prevLogIndex, prevLogTerm, leaderCommit, entries);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated Replication", exception);
        }
    }

    public static byte[] encode(ReplicationResult result) {
        return BinaryWriter.allocate(25)
                .putLong(result.term())
                .put((byte) (result.success() ? 1 : 0))
                .putLong(result.matchIndex())
                .putLong(result.conflictIndex())
                .array();
    }

    public static ReplicationResult replicationResult(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            long term = bytes.getLong();
            boolean success = BinaryReader.readBoolean(bytes);
            long matchIndex = bytes.getLong();
            long conflictIndex = bytes.getLong();
            BinaryReader.requireEnd(bytes);
            return new ReplicationResult(term, success, matchIndex, conflictIndex);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated ReplicationResult", exception);
        }
    }

    /**
     * Encodes a Leadership Transfer election trigger with no membership truth.
     */
    public static byte[] encode(TimeoutNow request) {
        return BinaryWriter.allocate(16)
                .putLong(request.term())
                .putLong(request.barrierIndex())
                .array();
    }

    /**
     * Decodes a bounded Leadership Transfer election trigger.
     */
    public static TimeoutNow timeoutNow(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            TimeoutNow request = new TimeoutNow(bytes.getLong(), bytes.getLong());
            BinaryReader.requireEnd(bytes);
            return request;
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated TimeoutNow", exception);
        }
    }

    private static ByteBuffer read(byte[] payload) {
        return BinaryReader.wrap(payload, PeerProtocolCodec.MAX_PAYLOAD_BYTES);
    }

    private static byte[] idBytes(NodeId id) {
        return ProtocolText.encode(id.value());
    }

    private static NodeId readId(ByteBuffer bytes) {
        return new NodeId(ProtocolText.read(bytes));
    }
}

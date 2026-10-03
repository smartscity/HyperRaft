package io.hyperraft.runtime.peer;

import io.hyperraft.consensus.election.Vote;
import io.hyperraft.consensus.election.VotePhase;
import io.hyperraft.consensus.election.VoteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.core.protocol.ReplicationResult;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class RaftPeerCodec {
    private static final byte REPLICATION_VERSION = 2;
    private static final int MAX_ID_BYTES = 1024;
    private static final int MAX_ENTRY_BYTES = 32 * 1024;
    private static final int MAX_REPLICATION_BYTES = 64 * 1024;

    private RaftPeerCodec() {
    }

    public static byte[] encode(Vote vote) {
        byte[] candidate = idBytes(vote.candidateId());
        ByteBuffer bytes = allocate(1 + 8 * 3 + 4 + candidate.length);
        bytes.put((byte) (vote.phase() == VotePhase.PRE_VOTE ? 1 : 2));
        bytes.putLong(vote.term()).putLong(vote.lastLogIndex()).putLong(vote.lastLogTerm());
        bytes.putInt(candidate.length).put(candidate);
        return bytes.array();
    }

    public static Vote vote(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            int phaseCode = Byte.toUnsignedInt(bytes.get());
            VotePhase phase = switch (phaseCode) {
                case 1 -> VotePhase.PRE_VOTE;
                case 2 -> VotePhase.ELECTION;
                default -> throw new IllegalArgumentException("vote phase");
            };
            long term = bytes.getLong();
            long lastLogIndex = bytes.getLong();
            long lastLogTerm = bytes.getLong();
            NodeId candidate = readId(bytes);
            requireEnd(bytes);
            return new Vote(term, candidate, lastLogIndex, lastLogTerm, phase);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated Vote", exception);
        }
    }

    public static byte[] encode(VoteResult result) {
        return allocate(9).putLong(result.term()).put((byte) (result.granted() ? 1 : 0)).array();
    }

    public static VoteResult voteResult(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            long term = bytes.getLong();
            boolean granted = readBoolean(bytes);
            requireEnd(bytes);
            return new VoteResult(term, granted);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated VoteResult", exception);
        }
    }

    public static byte[] encode(Replication replication) {
        byte[] leader = idBytes(replication.leaderId());
        int size = 1 + 8 * 4 + 4 * 2 + leader.length;
        for (LogEntry entry : replication.entries()) {
            int length = entry.payload().length;
            if (length > MAX_ENTRY_BYTES) {
                throw new IllegalArgumentException("LogEntry payload too large");
            }
            size = Math.addExact(size, 8 * 2 + 1 + 4 + length);
        }
        if (size > MAX_REPLICATION_BYTES) {
            throw new IllegalArgumentException("Replication payload too large");
        }
        ByteBuffer bytes = allocate(size);
        bytes.put(REPLICATION_VERSION).putLong(replication.term())
                .putLong(replication.prevLogIndex());
        bytes.putLong(replication.prevLogTerm()).putLong(replication.leaderCommit());
        bytes.putInt(leader.length).put(leader);
        bytes.putInt(replication.entries().size());
        for (LogEntry entry : replication.entries()) {
            byte[] payload = entry.payload();
            bytes.putLong(entry.index()).putLong(entry.term())
                    .put((byte) (entry.kind() == LogEntryKind.DATA ? 1 : 2));
            bytes.putInt(payload.length).put(payload);
        }
        return bytes.array();
    }

    public static Replication replication(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            if (bytes.get() != REPLICATION_VERSION) {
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
            List<LogEntry> entries = new ArrayList<>(count);
            for (int index = 0; index < count; index++) {
                long logIndex = bytes.getLong();
                long logTerm = bytes.getLong();
                LogEntryKind kind = switch (bytes.get()) {
                    case 1 -> LogEntryKind.DATA;
                    case 2 -> LogEntryKind.NO_OP;
                    default -> throw new IllegalArgumentException("LogEntry kind");
                };
                int length = bytes.getInt();
                if (length < 0 || length > MAX_ENTRY_BYTES || length > bytes.remaining()) {
                    throw new IllegalArgumentException("LogEntry payload length");
                }
                byte[] entryPayload = new byte[length];
                bytes.get(entryPayload);
                entries.add(new LogEntry(logIndex, logTerm, kind, entryPayload));
            }
            requireEnd(bytes);
            return new Replication(term, leaderId, prevLogIndex,
                    prevLogTerm, leaderCommit, entries);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated Replication", exception);
        }
    }

    public static byte[] encode(ReplicationResult result) {
        return allocate(25).putLong(result.term())
                .put((byte) (result.success() ? 1 : 0))
                .putLong(result.matchIndex()).putLong(result.conflictIndex()).array();
    }

    public static ReplicationResult replicationResult(byte[] payload) {
        ByteBuffer bytes = read(payload);
        try {
            long term = bytes.getLong();
            boolean success = readBoolean(bytes);
            long matchIndex = bytes.getLong();
            long conflictIndex = bytes.getLong();
            requireEnd(bytes);
            return new ReplicationResult(term, success, matchIndex, conflictIndex);
        } catch (BufferUnderflowException exception) {
            throw new IllegalArgumentException("truncated ReplicationResult", exception);
        }
    }

    private static ByteBuffer allocate(int size) {
        return ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
    }

    private static ByteBuffer read(byte[] payload) {
        return ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN);
    }

    private static byte[] idBytes(NodeId id) {
        byte[] value = id.value().getBytes(StandardCharsets.UTF_8);
        if (value.length > MAX_ID_BYTES) {
            throw new IllegalArgumentException("NodeId too long");
        }
        return value;
    }

    private static NodeId readId(ByteBuffer bytes) {
        int length = bytes.getInt();
        if (length < 1 || length > MAX_ID_BYTES || length > bytes.remaining()) {
            throw new IllegalArgumentException("NodeId length");
        }
        byte[] value = new byte[length];
        bytes.get(value);
        return new NodeId(new String(value, StandardCharsets.UTF_8));
    }

    private static boolean readBoolean(ByteBuffer bytes) {
        byte value = bytes.get();
        if (value != 0 && value != 1) {
            throw new IllegalArgumentException("boolean field");
        }
        return value == 1;
    }

    private static void requireEnd(ByteBuffer bytes) {
        if (bytes.hasRemaining()) {
            throw new IllegalArgumentException("trailing payload bytes");
        }
    }
}

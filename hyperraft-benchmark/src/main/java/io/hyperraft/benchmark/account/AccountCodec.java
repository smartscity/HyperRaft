package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import io.hyperraft.core.command.Command;
import io.hyperraft.transport.codec.CommandCodec;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * Bounded version-one example codec for commands, result lists and snapshots.
 *
 * <p>It uses explicit lengths and tags; no Java object deserialization is used.
 * Snapshot integrity and publication are supplied by HyperRaft Snapshot storage.
 */
public final class AccountCodec implements CommandCodec {
    private static final int VERSION = 1;
    private static final int SNAPSHOT = 0x41434331;

    @FunctionalInterface
    private interface Writer<T> {
        void write(DataOutputStream out, T value) throws IOException;
    }
    @FunctionalInterface
    private interface Reader<T> {
        T read(DataInputStream in) throws IOException;
    }

    @Override
    public byte[] encode(Command<?> command) {
        return encode(out -> {
            out.writeInt(VERSION);
            if (command instanceof Request request) {
                out.writeByte(1);
                writeRequest(out, request);
            } else if (command instanceof Batch batch) {
                out.writeByte(2);
                out.writeLong(batch.baseRevision());
                out.writeLong(batch.resultRevision());
                writeList(out, batch.changes(), (stream, change) -> {
                    stream.writeInt(change.account());
                    writeAccount(stream, change.before());
                    writeAccount(stream, change.after());
                });
                writeList(out, batch.results(), AccountCodec::writeResult);
                writeList(out, batch.facts(), AccountCodec::writeFact);
                writeList(out, batch.events(), AccountCodec::writeEvent);
            } else if (command instanceof Commands commands) {
                out.writeByte(3);
                writeList(out, commands.requests(), AccountCodec::writeRequest);
            } else {
                throw new IllegalArgumentException("account command");
            }
        });
    }

    @Override
    public Command<?> decode(byte[] bytes) {
        return decode(bytes, in -> {
            version(in);
            int kind = in.readUnsignedByte();
            if (kind == 1) {
                return readRequest(in);
            }
            if (kind == 3) {
                return new Commands(readList(in, 32, AccountCodec::readRequest));
            }
            if (kind != 2) {
                throw new IOException("account command kind");
            }
            long base = in.readLong();
            long after = in.readLong();
            var changes = readList(in, 64, stream -> new Change(stream.readInt(),
                    readAccount(stream), readAccount(stream)));
            return new Batch(base, after, changes, readList(in, 32, AccountCodec::readResult),
                    readList(in, 32, AccountCodec::readFact), readList(in, 32, AccountCodec::readEvent));
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> byte[] encodeResult(Command<R> command, R result) {
        List<Result> results = command instanceof Request ? List.of((Result) result) : (List<Result>) result;
        return encode(out -> {
            out.writeInt(VERSION);
            writeList(out, results, AccountCodec::writeResult);
        });
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R> R decodeResult(Command<R> command, byte[] bytes) {
        List<Result> results = decode(bytes, in -> {
            version(in);
            return readList(in, 32, AccountCodec::readResult);
        });
        return (R) (command instanceof Request ? results.getFirst() : results);
    }

    static void writeState(OutputStream destination, State state) throws IOException {
        var out = new DataOutputStream(destination);
        out.writeInt(SNAPSHOT);
        out.writeLong(state.revision());
        out.writeInt(state.accounts().size());
        for (var account : new TreeMap<>(state.accounts()).entrySet()) {
            out.writeInt(account.getKey());
            writeAccount(out, account.getValue());
        }
        writeList(out, List.copyOf(new TreeMap<>(state.receipts()).values()), AccountCodec::writeFact);
        writeList(out, state.outbox(), AccountCodec::writeEvent);
        out.flush();
    }

    static State readState(InputStream source) throws IOException {
        var in = new DataInputStream(source);
        if (in.readInt() != SNAPSHOT) {
            throw new IOException("account snapshot version");
        }
        long revision = in.readLong();
        var accounts = new TreeMap<Integer, Account>();
        int count = count(in, 1024);
        for (int i = 0; i < count; i++) {
            if (accounts.put(in.readInt(), readAccount(in)) != null) {
                throw new IOException("duplicate account");
            }
        }
        var receipts = new TreeMap<Long, Fact>();
        for (Fact fact : readList(in, MAX_RECEIPTS, AccountCodec::readFact)) {
            if (receipts.put(fact.request().id(), fact) != null) {
                throw new IOException("duplicate receipt");
            }
        }
        var events = readList(in, MAX_RECEIPTS, AccountCodec::readEvent);
        if (in.read() != -1) {
            throw new IOException("trailing account snapshot bytes");
        }
        return new State(revision, accounts, receipts, events);
    }

    private static void writeRequest(DataOutputStream out, Request value) throws IOException {
        out.writeLong(value.id());
        out.writeInt(value.source());
        out.writeInt(value.destination());
        out.writeLong(value.amount());
    }

    private static Request readRequest(DataInputStream in) throws IOException {
        return new Request(in.readLong(), in.readInt(), in.readInt(), in.readLong());
    }

    private static void writeAccount(DataOutputStream out, Account value) throws IOException {
        out.writeLong(value.balance());
        out.writeLong(value.version());
    }

    private static Account readAccount(DataInputStream in) throws IOException {
        return new Account(in.readLong(), in.readLong());
    }

    private static void writeResult(DataOutputStream out, Result value) throws IOException {
        out.writeLong(value.id());
        out.writeByte(value.status().ordinal());
        out.writeLong(value.sourceBalance());
        out.writeLong(value.destinationBalance());
        out.writeLong(value.entityVersion());
    }

    private static Result readResult(DataInputStream in) throws IOException {
        long id = in.readLong();
        int status = in.readUnsignedByte();
        if (status >= Status.values().length) {
            throw new IOException("account result status");
        }
        return new Result(id, Status.values()[status], in.readLong(), in.readLong(), in.readLong());
    }

    private static void writeFact(DataOutputStream out, Fact value) throws IOException {
        writeRequest(out, value.request());
        writeResult(out, value.result());
    }

    private static Fact readFact(DataInputStream in) throws IOException {
        return new Fact(readRequest(in), readResult(in));
    }

    private static void writeEvent(DataOutputStream out, Event value) throws IOException {
        out.writeLong(value.requestId());
        out.writeInt(value.source());
        out.writeInt(value.destination());
        out.writeLong(value.amount());
    }

    private static Event readEvent(DataInputStream in) throws IOException {
        return new Event(in.readLong(), in.readInt(), in.readInt(), in.readLong());
    }

    private static <T> void writeList(DataOutputStream out, List<T> values, Writer<T> writer) throws IOException {
        out.writeInt(values.size());
        for (T value : values) {
            writer.write(out, value);
        }
    }

    private static <T> List<T> readList(DataInputStream in, int max, Reader<T> reader) throws IOException {
        int count = count(in, max);
        var values = new ArrayList<T>(count);
        for (int i = 0; i < count; i++) {
            values.add(reader.read(in));
        }
        return List.copyOf(values);
    }

    private static int count(DataInputStream in, int max) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > max) {
            throw new IOException("account collection bound");
        }
        return count;
    }

    private static void version(DataInputStream in) throws IOException {
        if (in.readInt() != VERSION) {
            throw new IOException("account codec version");
        }
    }

    private static byte[] encode(IoConsumer writer) {
        try {
            var bytes = new ByteArrayOutputStream();
            writer.write(new DataOutputStream(bytes));
            if (bytes.size() > 32768) {
                throw new IllegalArgumentException("account payload bound");
            }
            return bytes.toByteArray();
        } catch (IOException failure) {
            throw new IllegalArgumentException("account encoding", failure);
        }
    }

    private static <T> T decode(byte[] bytes, Reader<T> reader) {
        if (bytes.length > 32768) {
            throw new IllegalArgumentException("account payload bound");
        }
        try {
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            T value = reader.read(in);
            if (in.available() != 0) {
                throw new IOException("trailing account bytes");
            }
            return value;
        } catch (IOException failure) {
            throw new IllegalArgumentException("account decoding", failure);
        }
    }

    @FunctionalInterface
    private interface IoConsumer {
        void write(DataOutputStream out) throws IOException;
    }
}

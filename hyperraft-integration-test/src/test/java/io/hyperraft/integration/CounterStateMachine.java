package io.hyperraft.integration;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.snapshot.SnapshotImage;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** A deterministic business model; no Raft implementation type appears here. */
final class CounterStateMachine implements SnapshotStateMachine {
    record Add(long amount) implements Command<Long> { }
    record Value() implements Query<Long> { }

    private long value;
    private final List<Long> appliedAmounts = new ArrayList<>();
    private final int snapshotPaddingBytes;
    private boolean failNextSnapshot;

    CounterStateMachine() {
        this(0);
    }

    CounterStateMachine(int snapshotPaddingBytes) {
        if (snapshotPaddingBytes < 0 || snapshotPaddingBytes > 1_000_000) {
            throw new IllegalArgumentException("Snapshot test padding");
        }
        this.snapshotPaddingBytes = snapshotPaddingBytes;
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized <R> R apply(Command<R> command) {
        if (!(command instanceof Add add)) {
            throw new IllegalArgumentException("unexpected Counter command: " + command);
        }
        value += add.amount();
        appliedAmounts.add(add.amount());
        return (R) Long.valueOf(value);
    }

    @Override
    @SuppressWarnings("unchecked")
    public synchronized <R> R query(Query<R> query) {
        if (!(query instanceof Value)) {
            throw new IllegalArgumentException("unexpected Counter query: " + query);
        }
        return (R) Long.valueOf(value);
    }

    synchronized long observedValue() {
        return value;
    }

    synchronized List<Long> appliedAmounts() {
        return List.copyOf(appliedAmounts);
    }

    synchronized void failNextSnapshot() {
        failNextSnapshot = true;
    }

    @Override
    public synchronized SnapshotImage capture() {
        boolean fail = failNextSnapshot;
        failNextSnapshot = false;
        return new CounterImage(value, List.copyOf(appliedAmounts), snapshotPaddingBytes, fail);
    }

    @Override
    public SnapshotImage readSnapshot(InputStream source) throws IOException {
        DataInputStream input = new DataInputStream(source);
        long capturedValue = input.readLong();
        int size = input.readInt();
        if (size < 0 || size > 1_000_000) {
            throw new IOException("invalid Counter Snapshot count");
        }
        List<Long> amounts = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            amounts.add(input.readLong());
        }
        int padding = input.readInt();
        if (padding < 0 || padding > 1_000_000) {
            throw new IOException("invalid Counter Snapshot padding");
        }
        byte[] buffer = new byte[4096];
        int remaining = padding;
        while (remaining > 0) {
            int count = Math.min(remaining, buffer.length);
            input.readFully(buffer, 0, count);
            for (int index = 0; index < count; index++) {
                if (buffer[index] != 0) {
                    throw new IOException("invalid Counter Snapshot padding byte");
                }
            }
            remaining -= count;
        }
        if (input.read() != -1) {
            throw new IOException("trailing Counter Snapshot bytes");
        }
        return new CounterImage(capturedValue, List.copyOf(amounts), padding, false);
    }

    @Override
    public synchronized void restore(SnapshotImage image) {
        CounterImage captured = (CounterImage) image;
        appliedAmounts.clear();
        appliedAmounts.addAll(captured.amounts());
        value = captured.value();
    }

    private record CounterImage(long value, List<Long> amounts, int paddingBytes,
                                boolean failWrite)
            implements SnapshotImage {
        @Override
        public void writeTo(OutputStream destination) throws IOException {
            if (failWrite) {
                throw new IOException("injected Snapshot save failure");
            }
            DataOutputStream output = new DataOutputStream(destination);
            output.writeLong(value);
            output.writeInt(amounts.size());
            for (long amount : amounts) {
                output.writeLong(amount);
            }
            output.writeInt(paddingBytes);
            byte[] zeros = new byte[4096];
            for (int remaining = paddingBytes; remaining > 0; ) {
                int count = Math.min(remaining, zeros.length);
                output.write(zeros, 0, count);
                remaining -= count;
            }
            output.flush();
        }
    }
}

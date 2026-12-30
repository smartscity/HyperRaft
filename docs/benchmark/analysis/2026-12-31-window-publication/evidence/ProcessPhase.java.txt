package io.hyperraft.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.BooleanSupplier;
import java.util.concurrent.locks.LockSupport;

/**
 * Bounded host-local rendezvous for three JVMs. No request uses this channel.
 *
 * <p>One atomic file creation elects the only driver after native leadership.
 * An interrupted or missing sibling fails the cell. Files belong to the
 * parent, which creates a new directory for every cell.
 */
record ProcessPhase(Path directory, int local, long deadline) {
    static void await(BooleanSupplier ready, long deadline) {
        while (!ready.getAsBoolean()) {
            if (Thread.currentThread().isInterrupted() || System.nanoTime() >= deadline) {
                throw new IllegalStateException("process phase interrupted or deadline exceeded");
            }
            LockSupport.parkNanos(2_000_000);
        }
    }

    boolean claimDriver(ProcessVoter voter) throws IOException {
        Path owner = directory.resolve("driver");
        await(() -> Files.exists(owner) || voter.leaderTerm() > 0, deadline);
        if (voter.leaderTerm() > 0) {
            Files.createFile(owner);
            return true;
        }
        return false;
    }

    void join(String stage) throws IOException {
        Files.createFile(directory.resolve(stage + local));
        for (int i = 0; i < 3; i++) {
            Path marker = directory.resolve(stage + i);
            await(() -> Files.isRegularFile(marker), deadline);
        }
    }

    long publishIndex(String stage, boolean driver, long index) throws IOException {
        Path end = directory.resolve(stage);
        if (driver) {
            Path temporary = directory.resolve(stage + ".tmp");
            Files.writeString(temporary, Long.toString(index));
            Files.move(temporary, end, StandardCopyOption.ATOMIC_MOVE);
        }
        await(() -> Files.isRegularFile(end), deadline);
        return Long.parseLong(Files.readString(end));
    }
}

package io.hyperraft.tools.concurrent;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Shutdown policy is explicit: state callbacks must drain before their storage
 * closes.
 */
public enum ShutdownPolicy {
    DRAIN {
        @Override
        void finish(ExecutorService executor) {
            boolean interrupted = false;
            try {
                while (!executor.isTerminated()) {
                    try {
                        executor.awaitTermination(1, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        interrupted = true;
                    }
                }
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    },
    INTERRUPT_AFTER_TIMEOUT {
        @Override
        void finish(ExecutorService executor) {
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                    executor.awaitTermination(5, TimeUnit.SECONDS);
                }
            } catch (InterruptedException interrupted) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    };

    abstract void finish(ExecutorService executor);
}

package io.hyperraft.integration;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

/**
 * Captures bounded thread evidence before a test-owned JVM is torn down.
 *
 * <p>The failing test thread owns the attach command and always terminates it.
 * No background worker or retry is created. Capture failures are evidence, not
 * substitutes for the original test failure. No command-line or property
 * inventory is requested from the target JVM.
 */
final class ProcessThreadDump {
    private static final int MAX_OUTPUT = 65536;
    private static final Duration DEADLINE = Duration.ofSeconds(3);

    private ProcessThreadDump() {
    }

    /**
     * Attempts one JDK thread dump of a child owned by the calling fixture.
     */
    static Capture target(Process target) {
        if (!target.isAlive()) {
            return new Capture("TARGET_EXITED", "");
        }
        try {
            Path command = Path.of(System.getProperty("java.home"), "bin", "jcmd");
            Process diagnostic = new ProcessBuilder(command.toString(),
                    Long.toString(target.pid()), "Thread.print", "-l")
                    .redirectErrorStream(true).start();
            return collect(diagnostic, DEADLINE, MAX_OUTPUT);
        } catch (IOException failure) {
            return new Capture("UNAVAILABLE:" + failure.getClass().getSimpleName(), "");
        }
    }

    /**
     * Captures up to 128 parent threads and 32 frames each, capped at 64 Ki characters.
     */
    static Capture current() {
        var bean = ManagementFactory.getThreadMXBean();
        long[] ids = bean.getAllThreadIds();
        var infos = bean.getThreadInfo(Arrays.copyOf(ids, Math.min(ids.length, 128)), 32);
        var text = new StringBuilder();
        for (var info : infos) {
            if (info == null) {
                continue;
            }
            text.append(info.getThreadName()).append(' ').append(info.getThreadState())
                    .append(" lock=").append(info.getLockName()).append('\n');
            for (var frame : info.getStackTrace()) {
                text.append("  at ").append(frame).append('\n');
            }
            if (text.length() >= MAX_OUTPUT) {
                return new Capture("TRUNCATED", text.substring(0, MAX_OUTPUT));
            }
        }
        return new Capture(ids.length > 128 ? "TRUNCATED" : "COMPLETE", text.toString());
    }

    /**
     * Drains a diagnostic command on the caller thread with bounded bytes and time.
     *
     * <p>Only currently available pipe bytes are read. A full pipe cannot block
     * command termination, and command exit alone never establishes complete
     * evidence when output exceeded the bound. This method owns command cleanup.
     */
    static Capture collect(Process command, Duration budget, int limit) {
        var bytes = new ByteArrayOutputStream(Math.min(limit, 8192));
        long started = System.nanoTime();
        try (var input = command.getInputStream()) {
            while (true) {
                int available = input.available();
                if (available > 0) {
                    int remaining = limit - bytes.size();
                    if (remaining == 0) {
                        return captured("TRUNCATED", bytes);
                    }
                    bytes.write(input.readNBytes(Math.min(available, remaining)));
                    continue;
                }
                if (!command.isAlive()) {
                    return captured(command.exitValue() == 0 ? "COMPLETE"
                            : "COMMAND_FAILED:" + command.exitValue(), bytes);
                }
                if (System.nanoTime() - started >= budget.toNanos()) {
                    return captured("TIMED_OUT", bytes);
                }
                TimeUnit.MILLISECONDS.sleep(10);
            }
        } catch (IOException failure) {
            return captured("UNAVAILABLE:" + failure.getClass().getSimpleName(), bytes);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return captured("INTERRUPTED", bytes);
        } finally {
            if (command.isAlive()) {
                command.destroyForcibly();
                try {
                    command.waitFor(1, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static Capture captured(String status, ByteArrayOutputStream bytes) {
        return new Capture(status, bytes.toString(StandardCharsets.UTF_8));
    }

    /**
     * Immutable capture outcome with an explicit completeness status.
     */
    record Capture(String status, String text) {
    }
}

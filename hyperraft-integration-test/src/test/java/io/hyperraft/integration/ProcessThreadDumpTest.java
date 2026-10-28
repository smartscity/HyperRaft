package io.hyperraft.integration;

import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies real child capture and bounded diagnostic-command failure paths.
 */
class ProcessThreadDumpTest {
    @Test
    void capturesLiveChildBeforeTeardownWithoutStoppingIt() throws Exception {
        Process child = child("sleep");
        try {
            ready(child);
            var capture = ProcessThreadDump.target(child);
            assertEquals("COMPLETE", capture.status(), capture.text());
            assertTrue(capture.text().contains("diagnostic-fixture-main"), capture.text());
            assertTrue(capture.text().contains("TIMED_WAITING"), capture.text());
            assertTrue(child.isAlive(), "thread capture must not terminate the target");
        } finally {
            stop(child);
        }
        assertEquals("TARGET_EXITED", ProcessThreadDump.target(child).status());
    }

    @Test
    void stopsExcessiveOutputAndRetainsOnlyBoundedEvidence() throws Exception {
        Process child = child("flood");
        try {
            var capture = ProcessThreadDump.collect(child, Duration.ofSeconds(5), 1024);
            assertEquals("TRUNCATED", capture.status());
            assertEquals(1024, capture.text().length());
            assertFalse(child.isAlive());
        } finally {
            stop(child);
        }
    }

    @Test
    void stopsStuckCaptureAndRetainsPartialEvidence() throws Exception {
        Process child = child("sleep");
        try {
            ready(child);
            var capture = ProcessThreadDump.collect(child, Duration.ofMillis(100), 1024);
            assertEquals("TIMED_OUT", capture.status());
            assertTrue(capture.text().contains("READY"));
            assertFalse(child.isAlive());
        } finally {
            stop(child);
        }
    }

    @Test
    void reportsCommandFailureWithoutClaimingAThreadDump() throws Exception {
        Process child = child("fail");
        try {
            var capture = ProcessThreadDump.collect(child, Duration.ofSeconds(5), 1024);
            assertEquals("COMMAND_FAILED:7", capture.status());
            assertTrue(capture.text().contains("unavailable"));
        } finally {
            stop(child);
        }
    }

    private static Process child(String mode) throws Exception {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("hyperraft.test.classpath", System.getProperty("java.class.path")),
                Child.class.getName(), mode).redirectErrorStream(true).start();
    }

    private static void ready(Process child) throws Exception {
        long started = System.nanoTime();
        while (child.isAlive() && child.getInputStream().available() == 0
                && System.nanoTime() - started < Duration.ofSeconds(5).toNanos()) {
            TimeUnit.MILLISECONDS.sleep(10);
        }
        assertTrue(child.isAlive());
        assertTrue(child.getInputStream().available() > 0, "child did not become ready");
    }

    private static void stop(Process child) throws Exception {
        child.destroyForcibly();
        assertTrue(child.waitFor(5, TimeUnit.SECONDS), "test child did not terminate");
    }

    /**
     * Independent JVM entry point with deterministic diagnostic-command behaviors.
     */
    public static final class Child {
        public static void main(String[] args) throws Exception {
            Thread.currentThread().setName("diagnostic-fixture-main");
            if (args[0].equals("fail")) {
                System.out.println("unavailable");
                System.exit(7);
            }
            System.out.println("READY");
            if (args[0].equals("flood")) {
                while (true) {
                    System.out.print("x".repeat(4096));
                    System.out.flush();
                }
            }
            Thread.sleep(30000);
        }
    }
}

package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.diagnostics.AtomicWriteProbe;
import java.nio.file.Path;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;

class AtomicWriteProbeTest {
    @Test
    void observerKeepsNestedFailedCallsAndDisablesCleanly(@org.junit.jupiter.api.io.TempDir Path data)
            throws Exception {
        AtomicWriteProbe.initialize();
        assertNull(AtomicWriteProbe.begin("disabled", "()V"));
        Path file = data.resolve("atomic.jfr");
        try (var recording = new Recording()) {
            recording.enable("io.hyperraft.AtomicWriteProbe");
            recording.start();
            var outer = AtomicWriteProbe.begin("outer", "()V");
            var inner = AtomicWriteProbe.begin("inner", "()V");
            AtomicWriteProbe.finish(inner, new IllegalStateException("observed failure"));
            AtomicWriteProbe.finish(outer, null);
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file).stream().filter(event ->
                event.getEventType().getName().equals("io.hyperraft.AtomicWriteProbe")).toList();
        assertEquals(2, events.size());
        var inner = events.stream().filter(event -> event.getString("method").equals("inner")).findFirst().orElseThrow();
        var outer = events.stream().filter(event -> event.getString("method").equals("outer")).findFirst().orElseThrow();
        assertTrue(inner.getBoolean("failed"));
        assertFalse(outer.getBoolean("failed"));
        assertTrue(outer.getLong("startNanos") <= inner.getLong("startNanos"));
        assertTrue(outer.getLong("endNanos") >= inner.getLong("endNanos"));
        assertTrue(outer.getLong("cpuNanos") >= -1);
        assertNull(AtomicWriteProbe.begin("disabled-again", "()V"));
    }
}

package io.hyperraft.benchmark.diagnostics;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Qualifies batch timestamp semantics independently of native runtime batching.
 */
class AdmissionStageAgentTest {
    private record Append(byte[] payload) {}

    private static Append request(long id) {
        return new Append(ByteBuffer.allocate(13).putInt(1).put((byte) 1).putLong(id).array());
    }

    @Test
    void batchBoundaryPrecedesPerRequestObservationAndLegacyMarkersRemain(@TempDir Path temporary)
            throws Exception {
        Path file = temporary.resolve("admission.jfr");
        long boundary;
        try (var recording = new Recording()) {
            recording.enable(AccountStageTrace.StageEvent.class);
            recording.start();
            boundary = System.nanoTime();
            AdmissionStageAgent.batchDrained(List.of(request(1), request(2), request(3)), boundary);
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file).stream()
                .filter(event -> event.getEventType().getName().equals("io.hyperraft.AccountStage")).toList();
        assertEquals(3, events.size());
        assertEquals(List.of(1L, 2L, 3L), events.stream().map(event -> event.getLong("requestId")).toList());
        for (var event : events) {
            assertEquals("MAILBOX_DRAIN", event.getString("stage"));
            assertEquals(2, event.getInt("admissionSchema"));
            assertEquals(boundary, event.getLong("batchDrainedNanos"));
            assertTrue(event.getLong("startNanos") >= boundary);
            assertEquals(event.getLong("startNanos"), event.getLong("endNanos"));
        }
    }

    @Test
    void incompatibleShapeInvalidatesObservationWithoutChangingCaller(@TempDir Path temporary)
            throws Exception {
        Path file = temporary.resolve("invalid.jfr");
        try (var recording = new Recording()) {
            recording.enable(AccountStageTrace.StageEvent.class);
            recording.start();
            assertDoesNotThrow(() -> AdmissionStageAgent.batchDrained(List.of(new Object()), System.nanoTime()));
            recording.stop();
            recording.dump(file);
        }
        assertTrue(RecordingFile.readAllEvents(file).stream().anyMatch(event ->
                event.getEventType().getName().equals("io.hyperraft.AccountStage")
                        && event.getString("stage").equals("ADMISSION_PROBE_FAILED")));
    }
}

package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import jdk.jfr.consumer.RecordedEvent;

/**
 * Checks recorded class loading against the stable-start monotonic boundary.
 *
 * <p>The median epoch offset and P95 deviation match the offline atomic reducer.
 * Class-load events establish loading only, not completion of every initialization
 * action. Missing owned types fail, including cases accidentally sharing a JVM.
 */
final class SingleWriteStartupEvidence {
    private static final List<String> REQUIRED = List.of(
            "io.hyperraft.runtime.state.ApplyResultNotification",
            "io.hyperraft.runtime.state.WriteApplication$State",
            "io.hyperraft.server.write.WriteCompletionTracker$1",
            "io.hyperraft.observability.metric.ClientObservation");

    private SingleWriteStartupEvidence() {
    }

    /**
     * Preserves the existing uncertainty margin without moving readiness later.
     */
    static void requireBeforeStableStart(List<RecordedEvent> events, RecordedEvent ready,
                                        RecordedEvent request, BenchmarkEngine engine) {
        long[] offsets = events.stream()
                .filter(event -> event.getEventType().getName().equals("io.hyperraft.AtomicWriteProbe"))
                .filter(event -> event.getLong("startNanos") >= request.getLong("startNanos")
                        && event.getLong("startNanos") < request.getLong("endNanos"))
                .mapToLong(event -> epochNanos(event.getStartTime()) - event.getLong("startNanos"))
                .sorted().toArray();
        assertTrue(offsets.length > 0, "measured atomic calls must establish the clock alignment");
        int middle = offsets.length / 2;
        long offset = offsets.length % 2 == 1 ? offsets[middle]
                : (long) ((double) (offsets[middle - 1] + offsets[middle]) / 2.0);
        long[] deviations = Arrays.stream(offsets).map(value -> Math.abs(value - offset)).sorted().toArray();
        long tolerance = deviations[(int) ((deviations.length - 1) * .95)];
        List<RecordedEvent> loads = events.stream()
                .filter(event -> event.getEventType().getName().equals("jdk.ClassLoad")).toList();
        for (String name : engine == BenchmarkEngine.HYPERRAFT ? REQUIRED : List.<String>of()) {
            List<RecordedEvent> found = loads.stream()
                    .filter(event -> event.getClass("loadedClass").getName().equals(name)).toList();
            assertFalse(found.isEmpty(), "MISSING startup class-load evidence: " + name);
            for (RecordedEvent event : found) {
                requireMargin(event, ready.getLong("startNanos"), offset, tolerance);
            }
        }
        List<String> observedTypes = engine == BenchmarkEngine.HYPERRAFT
                ? List.of("java.util.function.LongUnaryOperator",
                        "io.hyperraft.runtime.replica.ReplicaInboxWork$Appends",
                        "io.hyperraft.benchmark.account.AccountComputation")
                : List.of("io.hyperraft.benchmark.account.AccountComputation");
        loads.stream().filter(event -> observedTypes.contains(event.getClass("loadedClass").getName()))
                .forEach(event -> requireMargin(event, ready.getLong("startNanos"), offset, tolerance));
    }

    private static void requireMargin(RecordedEvent event, long stableStart, long offset, long tolerance) {
        long margin = stableStart - (epochNanos(event.getStartTime()) - offset + event.getDuration().toNanos());
        assertTrue(margin > tolerance, () -> "LATE startup class-load evidence: "
                + event.getClass("loadedClass").getName() + "; marginToStableStartNanos=" + margin
                + "; clockAlignmentP95DeviationNanos=" + tolerance);
    }

    private static long epochNanos(Instant instant) {
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }
}

package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.diagnostics.AccountStageTrace;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.locks.LockSupport;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Fixed-operation three-replica trace coverage, not a timed throughput sample.
 */
@Timeout(90)
@EnabledIfSystemProperty(named = "hyperraft.diagnostics", matches = "true")
class NormalStageTest {
    private record Pending(long id, long started, CompletableFuture<Result> result) {}

    @ParameterizedTest
    @EnumSource(BenchmarkEngine.class)
    void completeNativeTimeline(BenchmarkEngine engine, @org.junit.jupiter.api.io.TempDir Path data) throws Exception {
        Path output = Path.of("build/normal-stage-fixtures", engine.name());
        Files.createDirectories(output);
        Path recording = output.resolve("stages.jfr");
        try (var target = AccountComparisonCase.open(engine, AccountComparisonTarget.Mode.NORMAL, data)) {
            try (var ignored = BenchmarkRecording.startStages(recording)) {
                for (int batch = 0; batch < 2; batch++) {
                    List<Pending> pending = new ArrayList<>();
                    for (int i = 1; i <= 64; i++) {
                        long id = batch * 64L + i;
                        int from = (int) (id % 2);
                        long started = System.nanoTime();
                        pending.add(new Pending(id, started, target.submit(target.groups().getFirst(),
                                new Request(id, from, 1 - from, 1), Duration.ofSeconds(25))));
                    }
                    long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
                    while (!pending.isEmpty() && System.nanoTime() < deadline) {
                        target.poll();
                        var iterator = pending.iterator();
                        while (iterator.hasNext()) {
                            Pending request = iterator.next();
                            if (request.result().isDone()) {
                                assertEquals(request.id(), request.result().join().id());
                                AccountStageTrace.emit("REQUEST", "", request.id(), 0, 0,
                                        request.started(), System.nanoTime());
                                iterator.remove();
                            }
                        }
                        LockSupport.parkNanos(100_000);
                    }
                    assertTrue(pending.isEmpty());
                }
                target.verify(Duration.ofSeconds(15));
            }
            AccountComparisonCase.verifyHistory(target, AccountComparisonTarget.Mode.NORMAL, 128);
        }
        var events = RecordingFile.readAllEvents(recording);
        assertFalse(events.stream().anyMatch(event -> event.getThread() != null
                && "SIGUSR2 handler".equals(event.getThread().getJavaName())));
        assertEquals(128, events.stream().filter(event -> event.getEventType().getName()
                .equals("io.hyperraft.AccountStage") && event.getString("stage").equals("REQUEST")).count());
        Files.writeString(output.resolve("fixture.json"), BenchmarkReporter.json(Map.of(
                "engine", engine.name(), "successful", 128, "status", "PASS")));
    }
}

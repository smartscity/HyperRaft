package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

final class ApplyProgressPublicationTest {
    @Test
    void repeatedReadsRetainPublicationIdentityAndTimeWhileAgeIncreases() throws Exception {
        var publication = new ApplyProgressPublication();
        Instant before = Instant.now();
        publication.publish(17, ApplyStatus.RUNNING);
        Instant after = Instant.now();

        var first = publication.sample();
        Instant publishedAt = Instant.parse(first.observedAt());
        assertTrue(!publishedAt.isBefore(before) && !publishedAt.isAfter(after));
        assertEquals(2, first.sampleRevision());
        assertEquals(17, first.appliedIndex());
        Thread.sleep(10);
        var second = publication.sample();

        assertEquals(first.incarnation(), second.incarnation());
        assertEquals(first.sampleRevision(), second.sampleRevision());
        assertEquals(first.observedAt(), second.observedAt());
        assertEquals(first.appliedIndex(), second.appliedIndex());
        assertEquals(first.status(), second.status());
        assertTrue(second.ageMillis() > first.ageMillis());
    }

    @Test
    void lifecyclePublicationsRetainTheLastAppliedIndexAndDoNotMutateOldViews() {
        var publication = new ApplyProgressPublication();
        publication.publish(23, ApplyStatus.RUNNING);
        var running = publication.sample();

        publication.publish(23, ApplyStatus.APPLY_FAILED);
        var failed = publication.sample();
        publication.publish(23, ApplyStatus.STOPPED);
        var stopped = publication.sample();

        assertEquals("RUNNING", running.status());
        assertEquals("APPLY_FAILED", failed.status());
        assertEquals("STOPPED", stopped.status());
        assertEquals(23, failed.appliedIndex());
        assertEquals(23, stopped.appliedIndex());
        assertEquals(running.sampleRevision() + 1, failed.sampleRevision());
        assertEquals(failed.sampleRevision() + 1, stopped.sampleRevision());
        assertEquals(running.incarnation(), stopped.incarnation());
        assertNotEquals(publication.sample().incarnation(),
                new ApplyProgressPublication().sample().incarnation());
    }

    @Test
    void invalidPublicationDoesNotReplaceTheLastValidSnapshotOrConsumeItsRevision() {
        var publication = new ApplyProgressPublication();
        publication.publish(9, ApplyStatus.RUNNING);
        var before = publication.sample();

        assertThrows(IllegalArgumentException.class,
                () -> publication.publish(-1, ApplyStatus.RUNNING));
        assertThrows(NullPointerException.class, () -> publication.publish(10, null));

        var retained = publication.sample();
        assertEquals(before.sampleRevision(), retained.sampleRevision());
        assertEquals(before.observedAt(), retained.observedAt());
        assertEquals(before.appliedIndex(), retained.appliedIndex());
        publication.publish(10, ApplyStatus.RUNNING);
        assertEquals(before.sampleRevision() + 1, publication.sample().sampleRevision());
    }

    @Test
    @Timeout(10)
    void concurrentReadersNeverCombineFieldsFromDifferentPublications() throws Exception {
        var publication = new ApplyProgressPublication();
        var firstPublished = new CountDownLatch(1);
        var firstRead = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var writer = workers.submit(() -> {
                publication.publish(1, ApplyStatus.INSTALLING);
                firstPublished.countDown();
                assertTrue(firstRead.await(5, TimeUnit.SECONDS));
                for (long index = 2; index <= 10_000; index++) {
                    publication.publish(index, index % 2 == 0
                            ? ApplyStatus.RUNNING : ApplyStatus.INSTALLING);
                    Thread.yield();
                }
                return null;
            });
            var reader = workers.submit(() -> {
                assertTrue(firstPublished.await(5, TimeUnit.SECONDS));
                assertEquals(1, publication.sample().appliedIndex());
                firstRead.countDown();
                long revision = 0;
                for (int read = 0; read < 5_000; read++) {
                    var sample = publication.sample();
                    assertEquals(sample.appliedIndex() + 1, sample.sampleRevision());
                    assertEquals(sample.appliedIndex() % 2 == 0 ? "RUNNING" : "INSTALLING",
                            sample.status());
                    assertTrue(sample.sampleRevision() >= revision);
                    assertTrue(sample.ageMillis() >= 0);
                    revision = sample.sampleRevision();
                }
                return null;
            });
            writer.get(5, TimeUnit.SECONDS);
            reader.get(5, TimeUnit.SECONDS);
        }
        assertEquals(10_000, publication.sample().appliedIndex());
    }
}

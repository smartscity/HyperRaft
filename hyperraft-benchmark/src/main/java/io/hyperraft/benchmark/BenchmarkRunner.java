package io.hyperraft.benchmark;

import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import com.sun.management.GarbageCollectionNotificationInfo;
import io.hyperraft.client.HyperRaftClient;
import io.hyperraft.client.WriteFailure;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.transport.rpc.WriteStatus;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.concurrent.locks.LockSupport;
import javax.management.NotificationEmitter;
import javax.management.NotificationListener;

/** Drives the public asynchronous Client API; no direct Replica writes. */
public final class BenchmarkRunner {
    private final Duration settleTimeout;

    public BenchmarkRunner(Duration settleTimeout) {
        this.settleTimeout = settleTimeout;
    }

    public BenchmarkResult run(BenchmarkCluster cluster, BenchmarkScenario scenario,
                               int iteration) {
        cluster.awaitLeaders(Duration.ofSeconds(scenario.groups() >= 100 ? 180 : 90));
        Map<GroupId, Long> expected = new HashMap<>();
        for (GroupId group : cluster.groups()) expected.put(group, 0L);
        BenchmarkCluster.IncrementCommand command =
                new CounterCodec().command(scenario.payloadBytes());
        HyperRaftClient client = cluster.client(Math.max(scenario.inflight(), 1));
        try (client) {
            // A priming write establishes the Client's route before either timed phase.
            for (GroupId group : cluster.groups()) {
                client.execute(group, command).toCompletableFuture()
                        .get(30, TimeUnit.SECONDS);
                expected.merge(group, 1L, Long::sum);
            }
            BenchmarkScenario warmupSettings = new BenchmarkScenario(
                    scenario.name() + "-warmup", scenario.nodes(), scenario.groups(),
                    scenario.payloadBytes(), scenario.clients(),
                    Math.min(8, scenario.inflight()), scenario.mode(),
                    scenario.mode() == BenchmarkScenario.Mode.OPEN
                            ? Math.min(4, scenario.targetTps()) : 0,
                    scenario.hotPercent(), scenario.stripes(), Duration.ZERO,
                    scenario.warmup().isZero() ? Duration.ofNanos(1)
                            : scenario.warmup(), 1);
            Phase warmup = drive(cluster, client, warmupSettings, command,
                    scenario.warmup(), false);
            addExpected(expected, warmup.successes);
            if (warmup.failed.sum() > 0) {
                throw new IllegalStateException("warmup failed: " + warmup.failed.sum());
            }
            cluster.verify(expected, settleTimeout);
            Map<GroupId, String> beforeLeaders = cluster.leadership();
            Snapshot before = Snapshot.capture(cluster);
            Phase measured;
            long maxGcPauseMillis;
            try (GcPauseTracker pauses = new GcPauseTracker()) {
                measured = drive(cluster, client, scenario, command,
                        scenario.measure(), true);
                maxGcPauseMillis = pauses.maximum.get();
            }
            Snapshot after = Snapshot.capture(cluster);
            Map<GroupId, String> afterLeaders = cluster.leadership();
            addExpected(expected, measured.successes);
            String invalid = null;
            if (measured.backpressured.sum() > 0) invalid = "backpressure under overload";
            if (measured.unknownOutcomes.sum() > 0) {
                invalid = "ambiguous outcomes under overload";
            }
            if (measured.otherFailures.sum() > 0) invalid = "unexpected failed write";
            try {
                if (measured.unknownOutcomes.sum() > 0) {
                    cluster.verifyAmbiguous(expected, measured.ambiguousByGroup,
                            settleTimeout);
                } else {
                    cluster.verify(expected, settleTimeout);
                }
            } catch (RuntimeException mismatch) {
                invalid = "counter mismatch: " + mismatch.getMessage();
            }
            if (after.replicaFailure != null) invalid = after.replicaFailure;
            if (measured.success.sum() != measured.latency.count()) {
                invalid = "histogram count mismatch";
            }
            if (after.electionRounds > before.electionRounds
                    || leadershipChanged(beforeLeaders, afterLeaders)) {
                invalid = "leader election or term changed";
            }
            double seconds = measured.elapsedNanos / 1_000_000_000.0;
            Map<String, Integer> distribution = new LinkedHashMap<>();
            for (NodeId node : cluster.nodes()) distribution.put(node.value(), 0);
            for (String leader : afterLeaders.values()) {
                distribution.merge(leader.substring(0, leader.indexOf(':')), 1, Integer::sum);
            }
            Map<String, Long> groupSuccesses = new LinkedHashMap<>();
            measured.successes.forEach((group, count) ->
                    groupSuccesses.put(group.value(), count.sum()));
            long termChanges = beforeLeaders.entrySet().stream().filter(entry ->
                    !entry.getValue().equals(afterLeaders.get(entry.getKey()))).count();
            return new BenchmarkResult(scenario, iteration, invalid == null, invalid,
                    measured.elapsedNanos, measured.submitted.sum(), measured.success.sum(),
                    measured.failed.sum(), measured.unknownOutcomes.sum(),
                    measured.otherFailures.sum(), measured.backpressured.sum(),
                    measured.submitted.sum() / seconds,
                    measured.success.sum() / seconds,
                    measured.failed.sum() / seconds,
                    measured.backpressured.sum() / seconds,
                    measured.latency.percentile(50), measured.latency.percentile(90),
                    measured.latency.percentile(95), measured.latency.percentile(99),
                    measured.latency.percentile(99.9), measured.latency.maxNanos(),
                    measured.maxScheduleLag.get(),
                    measured.firstHalfLatency.percentile(99),
                    measured.secondHalfLatency.percentile(99),
                    measured.hotLatency.percentile(99),
                    measured.coldLatency.percentile(99),
                    (after.commitIndex - before.commitIndex) / Math.max(1, (long) seconds),
                    (after.appliedIndex - before.appliedIndex) / Math.max(1, (long) seconds),
                    Math.max(0, after.electionRounds - before.electionRounds),
                    termChanges,
                    (after.replicationRequests - before.replicationRequests)
                            / Math.max(1, (long) seconds),
                    (after.replicationEntries - before.replicationEntries)
                            / Math.max(1, (long) seconds),
                    Math.max(0, after.failedPeerSends - before.failedPeerSends),
                    Math.max(0, after.peerBackpressure - before.peerBackpressure),
                    Math.max(0, after.peerOutboundRejections
                            - before.peerOutboundRejections),
                    measured.maxInflight.get(), measured.maxPending.get(),
                    measured.maxApplyBacklog.get(), measured.maxApplyQueueDepth.get(),
                    measured.maxThreads.get(),
                    measured.firstHalfPendingMax.get(),
                    measured.secondHalfPendingMax.get(),
                    measured.firstHalfBacklogMax.get(),
                    measured.secondHalfBacklogMax.get(),
                    after.cpuPercentSince(before), after.heapUsed,
                    Math.max(0, after.gcCount - before.gcCount),
                    Math.max(0, after.youngGcCount - before.youngGcCount),
                    Math.max(0, after.oldGcCount - before.oldGcCount),
                    Math.max(0, after.gcMillis - before.gcMillis), maxGcPauseMillis,
                    before.allocatedBytes < 0 || after.allocatedBytes < 0 ? -1
                            : Math.max(0, after.allocatedBytes - before.allocatedBytes),
                    before.allocatedBytes < 0 || after.allocatedBytes < 0 ? -1
                            : Math.max(0, after.allocatedBytes - before.allocatedBytes)
                                    / seconds,
                    Map.copyOf(distribution), Map.copyOf(groupSuccesses),
                    measured.windowMetrics(scenario.measure()));
        } catch (Exception failure) {
            throw new IllegalStateException("benchmark iteration failed", failure);
        }
    }

    private static void addExpected(Map<GroupId, Long> expected,
                                    Map<GroupId, LongAdder> actual) {
        actual.forEach((group, count) -> expected.merge(group, count.sum(), Long::sum));
    }

    private Phase drive(BenchmarkCluster cluster, HyperRaftClient client,
                        BenchmarkScenario scenario,
                        BenchmarkCluster.IncrementCommand command,
                        Duration duration, boolean sample) throws Exception {
        Phase phase = new Phase(cluster.groups());
        if (duration.isZero()) return phase;
        ExecutorService submitters = new ThreadPoolExecutor(scenario.clients(),
                scenario.clients(), 0, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(64, scenario.inflight() * 2)),
                new ThreadPoolExecutor.CallerRunsPolicy());
        ExecutorService pacer = scenario.mode() == BenchmarkScenario.Mode.OPEN
                ? Executors.newSingleThreadExecutor() : null;
        long start = System.nanoTime();
        long deadline = start + duration.toNanos();
        phase.startNanos = start;
        phase.windowNanos = Math.max(1, duration.toNanos() / 3);
        phase.midpointNanos = start + duration.toNanos() / 2;
        Future<?> producer = null;
        try {
            sample(phase, cluster, client);
            if (scenario.mode() == BenchmarkScenario.Mode.CLOSED) {
                int workers = scenario.inflight();
                for (int i = 0; i < workers; i++) {
                    submitters.execute(() -> closedTask(phase, client, scenario,
                            command, deadline, submitters, sample));
                }
            } else {
                // A fixed schedule is independent of response completion. Intended send
                // time is the latency origin, so late producer wakeups are visible.
                producer = pacer.submit(() -> produceOpenLoop(phase, client, scenario, command,
                        start, deadline, submitters, sample));
            }
            while (System.nanoTime() < deadline) {
                sample(phase, cluster, client);
                LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
            }
            if (pacer != null) {
                pacer.shutdown();
                if (!pacer.awaitTermination(35, TimeUnit.SECONDS)) {
                    phase.failed.increment();
                    phase.otherFailures.increment();
                    pacer.shutdownNow();
                } else {
                    producer.get(1, TimeUnit.SECONDS);
                }
            }
            submitters.shutdown();
            if (!submitters.awaitTermination(35, TimeUnit.SECONDS)) {
                phase.failed.increment();
                phase.otherFailures.increment();
                submitters.shutdownNow();
            }
            long settle = System.nanoTime() + Duration.ofSeconds(35).toNanos();
            while (phase.outstanding.get() > 0 && System.nanoTime() < settle) {
                sample(phase, cluster, client);
                LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
            }
            if (phase.outstanding.get() > 0) {
                phase.failed.increment();
                phase.otherFailures.increment();
            }
            sample(phase, cluster, client);
            phase.elapsedNanos = System.nanoTime() - start;
            return phase;
        } finally {
            if (pacer != null) pacer.shutdownNow();
            submitters.shutdownNow();
        }
    }

    private void produceOpenLoop(Phase phase, HyperRaftClient client,
                                 BenchmarkScenario scenario,
                                 BenchmarkCluster.IncrementCommand command,
                                 long start, long deadline,
                                 ExecutorService submitters, boolean sample) {
        long sequence = 0;
        while (System.nanoTime() < deadline && !Thread.currentThread().isInterrupted()) {
            long intended = start + (sequence * 1_000_000_000L)
                    / scenario.targetTps();
            long wait = intended - System.nanoTime();
            if (wait > 0) LockSupport.parkNanos(Math.min(wait, 1_000_000));
            if (System.nanoTime() < intended) continue;
            if (intended >= deadline) break;
            long planned = intended;
            submitters.execute(() -> send(phase, client, scenario,
                    command, planned, sample));
            sequence++;
        }
    }

    private void closedTask(Phase phase, HyperRaftClient client,
                            BenchmarkScenario scenario,
                            BenchmarkCluster.IncrementCommand command,
                            long deadline, ExecutorService executor, boolean sample) {
        if (System.nanoTime() >= deadline) return;
        GroupId group = chooseGroup(phase.sequence.getAndIncrement(), scenario, phase.groups);
        long started = System.nanoTime();
        phase.submitted.increment();
        phase.outstanding.incrementAndGet();
        client.execute(group, command).whenComplete((result, failure) -> {
            complete(phase, group, started, failure, sample);
            if (System.nanoTime() < deadline && !executor.isShutdown()) {
                executor.execute(() -> closedTask(phase, client, scenario, command,
                        deadline, executor, sample));
            }
        });
    }

    private void send(Phase phase, HyperRaftClient client,
                      BenchmarkScenario scenario,
                      BenchmarkCluster.IncrementCommand command,
                      long intended, boolean sample) {
        phase.maxScheduleLag.accumulateAndGet(
                Math.max(0, System.nanoTime() - intended), Math::max);
        GroupId group = chooseGroup(phase.sequence.getAndIncrement(), scenario, phase.groups);
        phase.submitted.increment();
        phase.outstanding.incrementAndGet();
        client.execute(group, command).whenComplete((result, failure) ->
                complete(phase, group, intended, failure, sample));
    }

    static boolean leadershipChanged(Map<GroupId, String> before,
                                     Map<GroupId, String> after) {
        return !before.equals(after);
    }

    static GroupId chooseGroup(long sequence, BenchmarkScenario scenario,
                                       List<GroupId> groups) {
        if (groups.size() == 1) return groups.getFirst();
        if (scenario.hotPercent() > 0) {
            if (sequence % 100 < scenario.hotPercent()) return groups.getFirst();
            long coldSequence = (sequence / 100) * (100 - scenario.hotPercent())
                    + Math.max(0, sequence % 100 - scenario.hotPercent());
            return groups.get(1 + (int) (coldSequence % (groups.size() - 1)));
        }
        return groups.get((int) (sequence % groups.size()));
    }

    static void complete(Phase phase, GroupId group, long started,
                                 Throwable failure, boolean sample) {
        try {
            if (failure == null) {
                phase.success.increment();
                phase.successes.get(group).increment();
                if (sample) {
                    long elapsed = System.nanoTime() - started;
                    phase.latency.record(elapsed);
                    phase.windows[phase.window(started)].recordSuccess(elapsed);
                    if (started < phase.midpointNanos) {
                        phase.firstHalfLatency.record(elapsed);
                    } else {
                        phase.secondHalfLatency.record(elapsed);
                    }
                    if (group.equals(phase.groups.getFirst())) phase.hotLatency.record(elapsed);
                    else phase.coldLatency.record(elapsed);
                }
            } else {
                Throwable cause = failure instanceof CompletionException
                        ? failure.getCause() : failure;
                if (cause instanceof WriteFailure write
                        && write.status() == WriteStatus.BACKPRESSURE) {
                    phase.backpressured.increment();
                } else if (cause instanceof WriteFailure write
                        && write.status() == WriteStatus.UNKNOWN_OUTCOME) {
                    phase.failed.increment();
                    phase.unknownOutcomes.increment();
                    phase.ambiguousByGroup.get(group).increment();
                } else {
                    phase.failed.increment();
                    phase.otherFailures.increment();
                }
            }
        } finally {
            phase.outstanding.decrementAndGet();
        }
    }

    private static void sample(Phase phase, BenchmarkCluster cluster,
                               HyperRaftClient client) {
        phase.maxInflight.accumulateAndGet(client.inflightCount(), Math::max);
        phase.maxThreads.accumulateAndGet(
                ManagementFactory.getThreadMXBean().getThreadCount(), Math::max);
        int pending = 0;
        int backlog = 0;
        int queueDepth = 0;
        for (HyperRaftServer server : cluster.servers()) {
            queueDepth += server.pendingApplyGroups();
            for (GroupId group : cluster.groups()) {
                pending += server.pendingWrites(group);
                var apply = server.applyView(group);
                backlog += Math.max(0, apply.commitIndex() - apply.appliedIndex());
            }
        }
        phase.maxPending.accumulateAndGet(pending, Math::max);
        phase.maxApplyBacklog.accumulateAndGet(backlog, Math::max);
        phase.maxApplyQueueDepth.accumulateAndGet(queueDepth, Math::max);
        long gcCount = 0;
        for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
            gcCount += Math.max(0, bean.getCollectionCount());
        }
        phase.windows[phase.window(System.nanoTime())].recordSample(
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),
                pending, backlog, queueDepth, gcCount);
        if (System.nanoTime() < phase.midpointNanos) {
            phase.firstHalfPendingMax.accumulateAndGet(pending, Math::max);
            phase.firstHalfBacklogMax.accumulateAndGet(backlog, Math::max);
        } else {
            phase.secondHalfPendingMax.accumulateAndGet(pending, Math::max);
            phase.secondHalfBacklogMax.accumulateAndGet(backlog, Math::max);
        }
    }

    static final class Phase {
        final List<GroupId> groups;
        final Map<GroupId, LongAdder> successes = new LinkedHashMap<>();
        final Map<GroupId, LongAdder> ambiguousByGroup = new LinkedHashMap<>();
        final LongAdder submitted = new LongAdder();
        final LongAdder success = new LongAdder();
        final LongAdder failed = new LongAdder();
        final LongAdder unknownOutcomes = new LongAdder();
        final LongAdder otherFailures = new LongAdder();
        final LongAdder backpressured = new LongAdder();
        final AtomicInteger outstanding = new AtomicInteger();
        final AtomicLong sequence = new AtomicLong();
        final AtomicInteger maxInflight = new AtomicInteger();
        final AtomicInteger maxPending = new AtomicInteger();
        final AtomicInteger maxApplyBacklog = new AtomicInteger();
        final AtomicInteger maxApplyQueueDepth = new AtomicInteger();
        final AtomicInteger maxThreads = new AtomicInteger();
        final AtomicLong maxScheduleLag = new AtomicLong();
        final AtomicInteger firstHalfPendingMax = new AtomicInteger();
        final AtomicInteger secondHalfPendingMax = new AtomicInteger();
        final AtomicInteger firstHalfBacklogMax = new AtomicInteger();
        final AtomicInteger secondHalfBacklogMax = new AtomicInteger();
        final LatencyHistogram latency = new LatencyHistogram();
        final LatencyHistogram firstHalfLatency = new LatencyHistogram();
        final LatencyHistogram secondHalfLatency = new LatencyHistogram();
        final LatencyHistogram hotLatency = new LatencyHistogram();
        final LatencyHistogram coldLatency = new LatencyHistogram();
        final WindowState[] windows = {new WindowState(), new WindowState(),
                new WindowState()};
        volatile long elapsedNanos;
        volatile long midpointNanos;
        volatile long startNanos;
        volatile long windowNanos;
        Phase(List<GroupId> groups) {
            this.groups = groups;
            groups.forEach(group -> {
                successes.put(group, new LongAdder());
                ambiguousByGroup.put(group, new LongAdder());
            });
        }

        int window(long time) {
            return (int) Math.max(0, Math.min(2, (time - startNanos) / windowNanos));
        }

        List<BenchmarkResult.WindowMetric> windowMetrics(Duration duration) {
            List<BenchmarkResult.WindowMetric> result = new java.util.ArrayList<>();
            for (int index = 0; index < windows.length; index++) {
                WindowState window = windows[index];
                result.add(new BenchmarkResult.WindowMetric(index + 1,
                        window.success.sum(), window.success.sum()
                                / (duration.toNanos() / 3_000_000_000.0),
                        window.latency.percentile(99),
                        window.heapStart.get(), window.heapEnd.get(),
                        window.heapPeak.get(), window.pendingMax.get(),
                        window.backlogMax.get(), window.queueMax.get(),
                        window.gcEnd.get() - window.gcStart.get()));
            }
            return List.copyOf(result);
        }
    }

    private static final class WindowState {
        final LongAdder success = new LongAdder();
        final LatencyHistogram latency = new LatencyHistogram();
        final AtomicLong heapStart = new AtomicLong(-1);
        final AtomicLong heapEnd = new AtomicLong(-1);
        final AtomicLong heapPeak = new AtomicLong();
        final AtomicLong gcStart = new AtomicLong(-1);
        final AtomicLong gcEnd = new AtomicLong(-1);
        final AtomicInteger pendingMax = new AtomicInteger();
        final AtomicInteger backlogMax = new AtomicInteger();
        final AtomicInteger queueMax = new AtomicInteger();

        void recordSuccess(long nanos) {
            success.increment();
            latency.record(nanos);
        }

        void recordSample(long heap, int pending, int backlog,
                          int queueDepth, long gc) {
            heapStart.compareAndSet(-1, heap);
            heapEnd.set(heap);
            heapPeak.accumulateAndGet(heap, Math::max);
            gcStart.compareAndSet(-1, gc);
            gcEnd.set(gc);
            pendingMax.accumulateAndGet(pending, Math::max);
            backlogMax.accumulateAndGet(backlog, Math::max);
            queueMax.accumulateAndGet(queueDepth, Math::max);
        }
    }

    private record Snapshot(long wallNanos, long cpuNanos, long commitIndex,
                            long appliedIndex, long electionRounds,
                            long replicationRequests, long replicationEntries,
                            long failedPeerSends, long peerBackpressure,
                            long peerOutboundRejections,
                            long heapUsed, long gcCount, long youngGcCount,
                            long oldGcCount, long gcMillis,
                            long allocatedBytes, String replicaFailure) {
        static Snapshot capture(BenchmarkCluster cluster) {
            long committed = 0, applied = 0, rounds = 0;
            long requests = 0, entries = 0, failedSends = 0;
            String failure = null;
            for (GroupId group : cluster.groups()) {
                NodeId leader = cluster.leader(group);
                for (HyperRaftServer server : cluster.servers()) {
                    ReplicaView view = server.view(group);
                    rounds += view.electionRound();
                    requests += server.replica(group).replicationRequests();
                    entries += server.replica(group).replicationEntries();
                    failedSends += server.replica(group).failedSends();
                    if (view.failure() != null) failure = view.failure();
                    if (view.nodeId().equals(leader)) {
                        committed += view.commitIndex();
                        applied += server.applyView(group).appliedIndex();
                    }
                }
            }
            long backpressure = 0, outboundRejections = 0;
            for (HyperRaftServer server : cluster.servers()) {
                backpressure += server.peerTransportBackpressuredOffers();
                outboundRejections += server.peerTransportOutboundRejections();
            }
            long gcCount = 0, young = 0, old = 0, gcMillis = 0;
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                long count = Math.max(0, bean.getCollectionCount());
                gcCount += count;
                String name = bean.getName().toLowerCase(java.util.Locale.ROOT);
                if (name.contains("young") || name.contains("scavenge")) young += count;
                if (name.contains("old") || name.contains("marksweep")
                        || name.contains("tenured")) old += count;
                gcMillis += Math.max(0, bean.getCollectionTime());
            }
            long allocation = -1;
            if (ManagementFactory.getThreadMXBean() instanceof ThreadMXBean threads
                    && threads.isThreadAllocatedMemorySupported()) {
                allocation = 0;
                for (long bytes : threads.getThreadAllocatedBytes(threads.getAllThreadIds())) {
                    allocation += Math.max(0, bytes);
                }
            }
            long cpu = ManagementFactory.getOperatingSystemMXBean()
                    instanceof OperatingSystemMXBean os ? os.getProcessCpuTime() : -1;
            return new Snapshot(System.nanoTime(), cpu, committed, applied, rounds,
                    requests, entries, failedSends, backpressure, outboundRejections,
                    ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),
                    gcCount, young, old, gcMillis, allocation, failure);
        }

        double cpuPercentSince(Snapshot before) {
            if (cpuNanos < 0 || before.cpuNanos < 0) return -1;
            return 100.0 * (cpuNanos - before.cpuNanos)
                    / Math.max(1, wallNanos - before.wallNanos)
                    / Runtime.getRuntime().availableProcessors();
        }
    }

    private static final class GcPauseTracker implements AutoCloseable {
        final AtomicLong maximum = new AtomicLong();
        final List<NotificationEmitter> emitters = new java.util.ArrayList<>();
        final NotificationListener listener = (notification, handback) -> {
            if (GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION
                    .equals(notification.getType())) {
                long millis = GarbageCollectionNotificationInfo
                        .from((javax.management.openmbean.CompositeData)
                                notification.getUserData())
                        .getGcInfo().getDuration();
                maximum.accumulateAndGet(millis, Math::max);
            }
        };

        GcPauseTracker() {
            for (GarbageCollectorMXBean bean : ManagementFactory.getGarbageCollectorMXBeans()) {
                if (bean instanceof NotificationEmitter emitter) {
                    emitter.addNotificationListener(listener, null, null);
                    emitters.add(emitter);
                }
            }
        }

        @Override public void close() {
            for (NotificationEmitter emitter : emitters) {
                try {
                    emitter.removeNotificationListener(listener);
                } catch (javax.management.ListenerNotFoundException ignored) { }
            }
        }
    }
}

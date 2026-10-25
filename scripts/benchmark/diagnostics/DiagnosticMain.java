package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.LongAdder;

/**
 * Diagnostic-only multi-Group JRaft adapter over the original public benchmark.
 * Each Group uses an independent three-replica native topology in the same JVM.
 * Native per-Group listeners and pools are recorded as a comparison limitation.
 */
public final class DiagnosticMain {
    public static void main(String[] args) throws Exception {
        if (args.length != 5 || !args[0].equals("case") || !args[4].equals("jraft")) {
            BenchmarkMain.main(args);
            return;
        }
        var invocation = BenchmarkCase.read(Path.of(args[1]));
        var reporter = new BenchmarkReporter(Path.of(args[2]), "case", Path.of(args[3]), BenchmarkEngine.JRAFT);
        var result = BenchmarkExecution.run(new BenchmarkRunner(Duration.ofSeconds(45)), reporter,
                invocation.scenario(), invocation.iteration(),
                root -> invocation.scenario().groups() == 1
                        ? new JraftBenchmarkCluster(root, invocation.scenario())
                        : new Groups(root, invocation.scenario()));
        if (!result.valid()) {
            throw new IllegalStateException("invalid diagnostic iteration: " + result.invalidReason());
        }
    }

    private static final class Groups implements BenchmarkTarget {
        private final Map<GroupId, JraftBenchmarkCluster> groups = new LinkedHashMap<>();

        Groups(Path root, BenchmarkScenario scenario) {
            if (scenario.groups() < 1 || scenario.groups() > 4) {
                throw new IllegalArgumentException("diagnostic Group count outside 1..4");
            }
            try {
                for (int i = 1; i <= scenario.groups(); i++) {
                    var group = new GroupId("group-" + i);
                    var single = new BenchmarkScenario(scenario.name(), 3, 1, scenario.payloadBytes(),
                            scenario.clients(), scenario.inflight(), scenario.mode(), scenario.targetTps(),
                            scenario.hotPercent(), scenario.stripes(), scenario.warmup(), scenario.measure(), 1);
                    groups.put(group, new JraftBenchmarkCluster(root.resolve(group.value()), single, group));
                }
            } catch (RuntimeException failure) {
                close();
                throw failure;
            }
        }

        public List<GroupId> groups() { return List.copyOf(groups.keySet()); }
        public List<NodeId> nodes() { return groups.values().iterator().next().nodes(); }
        public void awaitLeaders(Duration timeout) { groups.values().forEach(group -> group.awaitLeaders(timeout)); }
        public Map<GroupId, String> leadership() {
            Map<GroupId, String> result = new LinkedHashMap<>();
            groups.forEach((id, group) -> result.put(id, group.leadership().get(id)));
            return result;
        }
        public BenchmarkWriteClient writeClient(int maximum) {
            Map<GroupId, BenchmarkWriteClient> clients = new LinkedHashMap<>();
            groups.forEach((id, group) -> clients.put(id, group.writeClient(maximum)));
            return new BenchmarkWriteClient() {
                public CompletionStage<Long> execute(GroupId group, BenchmarkCluster.IncrementCommand command) {
                    return clients.get(group).execute(group, command);
                }
                public int inflightCount() { return clients.values().stream().mapToInt(BenchmarkWriteClient::inflightCount).sum(); }
                public void close() { clients.values().forEach(BenchmarkWriteClient::close); }
            };
        }
        public BenchmarkObservation observe() {
            long committed = 0;
            long applied = 0;
            int backlog = 0;
            String failure = null;
            for (var group : groups.values()) {
                var value = group.observe();
                committed += value.committed();
                applied += value.applied();
                backlog += value.backlog();
                if (value.failure() != null) failure = value.failure();
            }
            return new BenchmarkObservation(committed, applied, -1, -1, backlog, -1, failure);
        }
        public void verify(Map<GroupId, Long> expected, Duration timeout) {
            groups.forEach((id, group) -> group.verify(Map.of(id, expected.get(id)), timeout));
        }
        public void verifyAmbiguous(Map<GroupId, Long> expected, Map<GroupId, LongAdder> ambiguous, Duration timeout) {
            groups.forEach((id, group) -> group.verifyAmbiguous(Map.of(id, expected.get(id)),
                    Map.of(id, ambiguous.get(id)), timeout));
        }
        public void close() {
            var failures = new ArrayList<RuntimeException>();
            groups.values().forEach(group -> { try { group.close(); } catch (RuntimeException failure) { failures.add(failure); } });
            if (!failures.isEmpty()) {
                var error = new IllegalStateException("multi-Group diagnostic cleanup failed");
                failures.forEach(error::addSuppressed);
                throw error;
            }
        }
    }
}

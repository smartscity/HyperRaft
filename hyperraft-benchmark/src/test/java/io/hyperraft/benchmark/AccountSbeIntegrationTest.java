package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import com.alipay.sofa.jraft.entity.PeerId;
import io.hyperraft.benchmark.account.AccountModel.Request;
import io.hyperraft.benchmark.account.AccountModel.Result;
import io.hyperraft.benchmark.account.AccountModel.Status;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.benchmark.account.AccountSbeCodecs;
import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.server.HyperRaftServer;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Checks native engines, business results and orderly restart replay of actual SBE logs.
 */
@Timeout(120)
class AccountSbeIntegrationTest {
    private static final Request REQUEST = new Request(1, 0, 1, 5);
    private static final Result EXPECTED = new Result(1, Status.SUCCESS, 995, 1005, 1);
    private static final GroupId GROUP = new GroupId("group-1");

    @Test
    void bothActualBenchmarkTargetsUseTheSelectedAccountSchema(@TempDir Path directory) throws Exception {
        String previous = System.getProperty(AccountBenchmarkCodecs.PROPERTY);
        try {
            System.setProperty(AccountBenchmarkCodecs.PROPERTY, "SBE");
            for (BenchmarkEngine engine : new BenchmarkEngine[] {BenchmarkEngine.HYPERRAFT, BenchmarkEngine.JRAFT}) {
                try (AccountComparisonTarget target = engine == BenchmarkEngine.HYPERRAFT
                        ? new HyperRaftAccountTarget(directory.resolve(engine.name()), AccountComparisonTarget.Mode.NORMAL, 1000)
                        : new JraftAccountTarget(directory.resolve(engine.name()), AccountComparisonTarget.Mode.NORMAL, 1000)) {
                    assertEquals(EXPECTED, target.submit(GROUP, REQUEST, Duration.ofSeconds(10))
                            .get(15, TimeUnit.SECONDS));
                    target.verify(Duration.ofSeconds(15));
                }
            }
        } finally {
            if (previous == null) {
                System.clearProperty(AccountBenchmarkCodecs.PROPERTY);
            } else {
                System.setProperty(AccountBenchmarkCodecs.PROPERTY, previous);
            }
        }
    }

    @Test
    void hyperRaftReplaysSbeBytesIntoFreshStateMachines(@TempDir Path directory) throws Exception {
        var codec = AccountSbeCodecs.create();
        var machines = new LinkedHashMap<NodeId, AccountStateMachine>();
        try (var fleet = new BenchmarkNodeFleet(directory, 3, 1, 2, (node, group) -> {
            var machine = new AccountStateMachine(1000, node.value());
            machines.put(node, machine);
            return machine;
        }, codec)) {
            HyperRaftServer leader = hyperLeader(fleet);
            var response = leader.writeLocally(GROUP, 1, codec.encode(REQUEST),
                    leader.view(GROUP).currentTerm(), Duration.ofSeconds(10)).get(15, TimeUnit.SECONDS);
            assertEquals(EXPECTED, codec.decodeResult(REQUEST, response.body()));
            await(() -> machines.values().stream().allMatch(machine -> machine.snapshot().receipts().size() == 1));
            var oldMachines = List.copyOf(machines.values());
            fleet.servers().forEach(HyperRaftServer::close);
            for (NodeId node : fleet.nodes()) {
                fleet.restart(node);
            }
            leader = hyperLeader(fleet);
            await(() -> machines.values().stream().allMatch(machine -> machine.snapshot().receipts().size() == 1));
            assertTrue(machines.values().stream().noneMatch(oldMachines::contains));
            response = leader.writeLocally(GROUP, 2, codec.encode(REQUEST),
                    leader.view(GROUP).currentTerm(), Duration.ofSeconds(10)).get(15, TimeUnit.SECONDS);
            assertEquals(EXPECTED, codec.decodeResult(REQUEST, response.body()), "replay must preserve idempotency");
        }
    }

    @Test
    void jraftReplaysSameSchemaWithStablePeerAddresses(@TempDir Path directory) throws Exception {
        var nodes = new ArrayList<JraftAccountNode>();
        try (var ports = new BenchmarkTcpPorts(3)) {
            var peers = ports.ports().stream().map(port -> new PeerId("127.0.0.1", port)).toList();
            for (int i = 0; i < 3; i++) {
                ports.release(i);
                nodes.add(new JraftAccountNode(directory.resolve("node-" + i), peers.get(i), peers,
                        List.of(GROUP), 1000, AccountSbeCodecs.create()));
            }
            var leader = jraftLeader(nodes);
            assertEquals(EXPECTED, leader.append(REQUEST, leader.machine().term()).get(15, TimeUnit.SECONDS));
            await(() -> nodes.stream().allMatch(node -> node.replica(GROUP).machine().account().snapshot().receipts().size() == 1));
            var oldMachines = nodes.stream().map(node -> node.replica(GROUP).machine()).toList();
            nodes.forEach(node -> node.stop(GROUP));
            nodes.forEach(node -> node.start(GROUP));
            leader = jraftLeader(nodes);
            await(() -> nodes.stream().allMatch(node -> node.replica(GROUP).machine().account().snapshot().receipts().size() == 1));
            assertTrue(nodes.stream().noneMatch(node -> oldMachines.contains(node.replica(GROUP).machine())));
            assertEquals(EXPECTED, leader.append(REQUEST, leader.machine().term()).get(15, TimeUnit.SECONDS));
        } finally {
            nodes.forEach(JraftAccountNode::close);
        }
    }

    private static HyperRaftServer hyperLeader(BenchmarkNodeFleet fleet) throws Exception {
        await(() -> fleet.servers().stream().filter(server -> server.view(GROUP).role() == ReplicaRole.LEADER).count() == 1);
        var leader = fleet.servers().stream().filter(server -> server.view(GROUP).role() == ReplicaRole.LEADER).findFirst().orElseThrow();
        long index = leader.replica(GROUP).readIndex(System.nanoTime() + Duration.ofSeconds(10).toNanos())
                .get(15, TimeUnit.SECONDS);
        await(() -> leader.applyView(GROUP).appliedIndex() >= index);
        return leader;
    }

    private static JraftAccountReplica jraftLeader(List<JraftAccountNode> nodes) {
        await(() -> nodes.stream().filter(node -> node.replica(GROUP).node().isLeader()
                && node.replica(GROUP).machine().term() > 0).count() == 1);
        return nodes.stream().map(node -> node.replica(GROUP)).filter(replica -> replica.node().isLeader()
                && replica.machine().term() > 0).findFirst().orElseThrow();
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(25).toNanos();
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(1_000_000);
        }
        assertTrue(condition.getAsBoolean(), "native account state did not converge");
    }
}

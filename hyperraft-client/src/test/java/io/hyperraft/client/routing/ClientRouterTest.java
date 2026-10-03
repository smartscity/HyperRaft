package io.hyperraft.client.routing;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.Registry;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

class ClientRouterTest {
    private final NodeId first = new NodeId("first");
    private final NodeId second = new NodeId("second");
    private final GroupId group = new GroupId("group");

    @Test
    void linearizableUsesHintButLocalUsesBootstrapAndNeitherRepeatsAttemptedNodes() {
        Registry registry =
                new Registry(
                        Map.of(new ClusterId("cluster"), Set.of(first, second)),
                        Map.of(
                                first,
                                new Node(first, new Endpoint("127.0.0.1", 20001)),
                                second,
                                new Node(second, new Endpoint("127.0.0.1", 20002))),
                        Map.of(first, "aeron", second, "aeron"));
        ClientRouter router =
                new ClientRouter(registry, List.of(first, second), Set.of(first, second), 2);
        router.hint(group, second);
        assertEquals(second, router.next(group, Set.of()).nodeId());
        assertEquals(
                second, router.selectRead(group, ReadConsistency.LINEARIZABLE, Set.of()).nodeId());
        assertEquals(first, router.selectRead(group, ReadConsistency.LOCAL, Set.of()).nodeId());
        assertEquals(first, router.next(group, Set.of(second)).nodeId());
        assertNull(router.next(group, Set.of(first, second)));
        router.hint(group, new NodeId("foreign"));
        assertNull(router.leader(group));
    }

    @Test
    void concurrentHintAdmissionCannotExceedCapacity() throws Exception {
        LeaderHints hints = new LeaderHints(Set.of(first), 4);
        try (var writers = Executors.newFixedThreadPool(4)) {
            for (int index = 0; index < 100; index++) {
                GroupId id = new GroupId("group-" + index);
                writers.execute(() -> hints.update(id, first));
            }
            writers.shutdown();
            assertTrue(writers.awaitTermination(3, TimeUnit.SECONDS));
        }
        int cached = 0;
        for (int index = 0; index < 100; index++) {
            if (hints.get(new GroupId("group-" + index)) != null) {
                cached++;
            }
        }
        assertEquals(4, cached);
    }
}

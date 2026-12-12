package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.admin.ControlClient;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.leadership.TransferIntent;
import io.hyperraft.core.leadership.TransferPurpose;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.AdminCommand;
import io.hyperraft.transport.rpc.AdminReason;
import io.hyperraft.transport.rpc.AdminReplicaState;
import io.hyperraft.transport.rpc.AdminStatus;
import io.hyperraft.transport.rpc.AdminTransferCommand;
import io.hyperraft.transport.rpc.AdminTransferPayload;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Proves the actual Client/Admin wire and Server adapter reach the ticket owners.
 */
class TransferAdminAeronTest {
    @TempDir Path directory;

    @Test
    void controlClientsDoNotResetCorrelationWhenRebindingTheSameEndpoint() throws Exception {
        var election = new ElectionConfig(
                Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
        try (var cluster = new ClusterHarness(directory, 3, election);
                var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(ClusterHarness.GROUP) >= 0, Duration.ofSeconds(20));
            var server = cluster.id(cluster.leaderIndex(ClusterHarness.GROUP));
            var lease = new NodeId("reused-control");
            var endpoint = new Endpoint("127.0.0.1", endpoints.reserve(lease));
            endpoints.release(lease);
            var transport = new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false);
            long previous = 0;
            for (int i = 0; i < 2; i++) {
                try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                        transport, endpoint, 1)) {
                    var response = client.request(server, ClusterHarness.GROUP,
                            new AdminCommand.ObserveReplicaState(null), Duration.ofSeconds(5))
                            .get(7, TimeUnit.SECONDS);
                    assertEquals(AdminStatus.SUCCESS, response.status());
                    assertNotEquals(previous, response.requestId());
                    previous = response.requestId();
                }
            }
        }
    }

    @Test
    void carriesTicketAndQuorumEvidenceAndRejectsTheOldEntryOverAeron() throws Exception {
        Duration rpc = Duration.ofSeconds(3);
        var config = new ElectionConfig(
                Duration.ofMillis(300), Duration.ofMillis(600), Duration.ofMillis(70));
        try (var cluster = new ClusterHarness(directory, 3, config);
             var endpoints = new ReservedEndpoints()) {
            cluster.startAll();
            cluster.await(() -> cluster.leaderIndex(ClusterHarness.GROUP) >= 0, Duration.ofSeconds(20));
            int source = cluster.leaderIndex(ClusterHarness.GROUP);
            int target = (source + 1) % 3;
            var controlId = new NodeId("ticket-test-control");
            var endpoint = new Endpoint("127.0.0.1", endpoints.reserve(controlId));
            endpoints.release(controlId);
            try (var client = new ControlClient(ClusterHarness.CLUSTER, cluster.discovery().registry(),
                    new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false),
                    endpoint, 1)) {
                var confirmation = client.request(cluster.id(source), ClusterHarness.GROUP,
                        new AdminTransferCommand.Confirm(UUID.randomUUID(), 0, null, null, rpc.toNanos()),
                        rpc).get(5, TimeUnit.SECONDS);
                assertEquals(AdminStatus.SUCCESS, confirmation.status());
                assertInstanceOf(AdminTransferPayload.Confirmed.class, confirmation.payload());
                var targetState = (AdminReplicaState) client.request(cluster.id(target), ClusterHarness.GROUP,
                        new AdminCommand.ObserveReplicaState(null), rpc).get(5, TimeUnit.SECONDS).payload();
                var intent = new TransferIntent(UUID.randomUUID(), cluster.id(target),
                        new ReplicaIncarnation(targetState.incarnation()),
                        TransferIntent.digest(ClusterHarness.CLUSTER, ClusterHarness.GROUP,
                                cluster.id(target), TransferPurpose.TRANSFER), TransferPurpose.TRANSFER, null);
                var prepared = client.request(cluster.id(source), ClusterHarness.GROUP,
                        new AdminTransferCommand.Prepare(intent, rpc.toNanos()), rpc).get(5, TimeUnit.SECONDS);
                assertEquals(AdminStatus.SUCCESS, prepared.status());
                var ticket = ((AdminTransferPayload.Prepared) prepared.payload()).ticket();
                var invalid = client.request(cluster.id(source), new GroupId("wrong-group"),
                        new AdminTransferCommand.Start(ticket, rpc.toNanos()), rpc);
                assertThrows(Exception.class, () -> invalid.get(5, TimeUnit.SECONDS));
                // The rejected envelope must return the sole pending credit.
                var legacy = client.request(cluster.id(source), ClusterHarness.GROUP,
                        new AdminCommand.TransferLeadership(cluster.id(target)), rpc).get(5, TimeUnit.SECONDS);
                assertEquals(AdminReason.TRANSFER_API_UPGRADE_REQUIRED, legacy.reason());
                var started = client.request(cluster.id(source), ClusterHarness.GROUP,
                        new AdminTransferCommand.Start(ticket, rpc.toNanos()), rpc).get(5, TimeUnit.SECONDS);
                assertEquals(AdminStatus.SUCCESS, started.status());
                assertInstanceOf(AdminTransferPayload.Observed.class, started.payload());
                cluster.await(() -> cluster.leaderIndex(ClusterHarness.GROUP) == target, Duration.ofSeconds(10));
                UUID nonce = UUID.randomUUID();
                var confirmed = client.request(cluster.id(target), ClusterHarness.GROUP,
                        new AdminTransferCommand.Confirm(nonce, ticket.sourceTerm(), null, null, rpc.toNanos()),
                        rpc).get(5, TimeUnit.SECONDS);
                var proof = ((AdminTransferPayload.Confirmed) confirmed.payload()).confirmation();
                assertEquals(nonce, proof.nonce());
                assertTrue(proof.fences(ticket));
            }
        }
    }
}

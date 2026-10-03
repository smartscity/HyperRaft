package io.hyperraft.runtime.peer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.ConfigurationCodec;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies that configuration entries survive the peer replication wire format.
 */
final class RaftPeerCodecMembershipTest {
    @Test
    void configurationEntryRoundTripsWithItsKindAndPayload() {
        byte[] payload = new ConfigurationCodec().encode(new StableMembership(
                new GroupMembershipConfig(Set.of(new NodeId("A")), Set.of(new NodeId("B")))));
        LogEntry configuration = new LogEntry(2, 1, LogEntryKind.CONFIGURATION, payload);
        Replication replication = new Replication(1, new NodeId("A"), 1, 1, 1,
                List.of(configuration));
        assertEquals(configuration, RaftPeerCodec.replication(
                RaftPeerCodec.encode(replication)).entries().getFirst());
    }
}

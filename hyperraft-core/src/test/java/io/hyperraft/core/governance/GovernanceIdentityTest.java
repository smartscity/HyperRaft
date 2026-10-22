package io.hyperraft.core.governance;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GovernanceIdentityTest {
    @Test
    void canonicalGoldenVectorPreservesPresenceAndOrder() {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("b", Arrays.asList(true, null));
        value.put("a", "1");
        assertEquals("050000000203000000016103000000013103000000016204000000020200",
                HexFormat.of().formatHex(CanonicalGovernanceEncoding.encode(value)));
        assertArrayEquals(CanonicalGovernanceEncoding.encode(value),
                CanonicalGovernanceEncoding.encode(Map.of("a", "1", "b", Arrays.asList(true, null))));
        assertNotEquals(digest(List.of("a", "b")), digest(List.of("b", "a")));
        assertNotEquals(digest(Map.of()), digest(java.util.Collections.singletonMap("a", null)));
        assertNotEquals(CanonicalGovernanceEncoding.digest("hyperraft-rebalance-plan-v1", value),
                CanonicalGovernanceEncoding.digest("hyperraft-admin-step-v1", value));
        byte[] unicode = CanonicalGovernanceEncoding.encode(Map.of("\uD800\uDC00", "", "\uE000", ""));
        assertEquals("ee8080", HexFormat.of().formatHex(Arrays.copyOfRange(unicode, 10, 13)),
                "UTF-8 key order differs from Java UTF-16 String order");
    }

    @Test
    void canonicalBoundsRejectLossyOrAmbiguousValues() {
        assertThrows(IllegalArgumentException.class, () -> CanonicalGovernanceEncoding.encode(1L));
        assertThrows(IllegalArgumentException.class, () -> CanonicalGovernanceEncoding.encode("\uD800"));
        assertThrows(IllegalArgumentException.class, () -> CanonicalGovernanceEncoding.identity("node\n"));
        assertThrows(IllegalArgumentException.class, () -> CanonicalGovernanceEncoding.encode("汉".repeat(342)));
        assertThrows(IllegalArgumentException.class,
                () -> CanonicalGovernanceEncoding.encode(java.util.Collections.nCopies(1024, "x".repeat(1024))));
        Object nested = "x";
        for (int index = 0; index < 17; index++) {
            nested = List.of(nested);
        }
        Object excessive = nested;
        assertThrows(IllegalArgumentException.class, () -> CanonicalGovernanceEncoding.encode(excessive));
    }

    @Test
    void ticketBindsVersionsAndHostingAttributionCannotChangeAction() {
        UUID authority = UUID.randomUUID();
        UUID operation = UUID.randomUUID();
        UUID step = UUID.randomUUID();
        UUID incarnation = UUID.randomUUID();
        var local = new NodeId("node-4");
        var versions = new AdminStepVersions.Hosting(new HostingVersion(UUID.randomUUID(), 4),
                HostingState.ABSENT);
        var input = new AdminStepInput.Ensure(new GroupMembershipConfig(Set.of(new NodeId("node-1")),
                Set.of(local)));
        var intent = new AdminStepIntent(authority, operation, step, new ClusterId("cluster"),
                new GroupId("g1"), local, incarnation, versions, input);
        var ticket = AdminStepTicket.issued(intent, 7);
        assertTrue(ticket.matches(intent));
        var changed = new AdminStepIntent(authority, operation, step, intent.clusterId(), intent.groupId(),
                local, incarnation, new AdminStepVersions.Hosting(versions.version().next(), HostingState.ABSENT),
                input);
        assertFalse(ticket.matches(changed));
        assertNotEquals(intent.inputDigest(), changed.inputDigest(), "catalog ABA cannot retain the same digest");
        var mutation = HostingMutation.of(ticket, HostingMutation.Effect.HOSTED, 5);
        assertTrue(mutation.matches(ticket));
        assertFalse(mutation.matches(AdminStepTicket.issued(intent, 8)));
        assertThrows(IllegalArgumentException.class, () -> mutation.cleaned(6));
        assertThrows(IllegalArgumentException.class,
                () -> HostingMutation.of(ticket, HostingMutation.Effect.CLEANED, 5));
        assertThrows(ArithmeticException.class,
                () -> new HostingVersion(UUID.randomUUID(), Long.MAX_VALUE).next());
        var historicalVoter = new AdminStepIntent(authority, operation, step,
                intent.clusterId(), intent.groupId(), new NodeId("node-1"), incarnation, versions, input);
        assertNotEquals(intent.inputDigest(), historicalVoter.inputDigest());
        assertThrows(IllegalArgumentException.class, () -> new AdminStepInput.Ensure(input.seed(), -1));
        var laterAdmission = new AdminStepIntent(authority, operation, step, intent.clusterId(), intent.groupId(),
                local, incarnation, versions, new AdminStepInput.Ensure(input.seed(), 5));
        assertNotEquals(intent.inputDigest(), laterAdmission.inputDigest());
        assertThrows(IllegalArgumentException.class,
                () -> new AdminStepTicket(authority, operation, step, intent.inputDigest(),
                        intent.clusterId(), intent.groupId(), local, incarnation, 7,
                        AdminStepAction.MEMBERSHIP, versions));
    }

    private static String digest(Object value) {
        return CanonicalGovernanceEncoding.digest("hyperraft-rebalance-plan-v1", value);
    }
}

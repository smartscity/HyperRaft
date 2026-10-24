package io.hyperraft.transport.rpc;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.*;
import io.hyperraft.core.leadership.*;
import io.hyperraft.core.membership.model.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminGovernanceCodecTest {
    private static final long LARGE = 9_007_199_254_741_001L;
    private final ClusterId cluster = new ClusterId("c");
    private final GroupId group = new GroupId("g");
    private final NodeId issuer = new NodeId("a");
    private final NodeId target = new NodeId("b");
    private final UUID authority = UUID.randomUUID();
    private final UUID incarnation = UUID.randomUUID();
    private final GroupMembershipConfig members = new GroupMembershipConfig(Set.of(issuer), Set.of());
    private final GroupMembership membership = new GroupMembership(new StableMembership(members), LARGE);
    private final String digest = MembershipDigest.of(membership);
    private final HostingVersion catalog = new HostingVersion(UUID.randomUUID(), LARGE);

    @Test
    void exactInputsTicketsAndClosedEvidenceAlternativesRoundTripWithoutPrecisionLoss() {
        var proof = new LeadershipConfirmation(cluster, group, issuer, new ReplicaIncarnation(incarnation),
                7, LARGE, digest, LARGE + 1, UUID.randomUUID());
        var removal = new CommittedRemoval(group, target, membership, proof.readIndex(), issuer, proof.term());
        var intents = List.of(
                intent(issuer, new AdminStepVersions.Membership(7, LARGE, digest, ReplicaIncarnation.fresh()),
                        new AdminStepInput.Membership(AdminStepInput.Change.REPLACE_VOTER, target, issuer, true)),
                intent(target, new AdminStepVersions.Hosting(catalog, HostingState.ABSENT),
                        new AdminStepInput.Ensure(new GroupMembershipConfig(Set.of(issuer), Set.of(target)))),
                intent(target, new AdminStepVersions.Hosting(catalog, HostingState.HOSTED),
                        new AdminStepInput.Destroy(removal, proof)));
        for (var intent : intents) {
            var ticket = AdminStepTicket.issued(intent, LARGE);
            for (var command : List.of(new AdminGovernanceCommand.Prepare(intent, 1000),
                    new AdminGovernanceCommand.Start(ticket, 1000),
                    new AdminGovernanceCommand.Inspect(ticket, UUID.randomUUID(), 1000),
                    new AdminGovernanceCommand.Retire(ticket, UUID.randomUUID(), UUID.randomUUID(), 1000))) {
                var request = request(command);
                var encoded = AdminRpcCodec.encodeRequest(request);
                assertEquals(7, encoded[0]);
                assertEquals(request, AdminRpcCodec.decodeRequest(encoded));
                malformed(encoded, true);
            }
            roundTrip(new AdminGovernancePayload.Prepared(ticket));
            UUID nonce = UUID.randomUUID();
            AdminStepEffect effect;
            AdminStepVersions actual;
            if (intent.action() == AdminStepAction.MEMBERSHIP) {
                effect = AdminStepEffect.Membership.of(membership);
                actual = intent.expectedVersions();
            } else {
                var state = intent.action() == AdminStepAction.ENSURE_REPLICA ? HostingState.HOSTED : HostingState.CLEANED;
                var mutation = HostingMutation.of(ticket, state == HostingState.HOSTED
                        ? HostingMutation.Effect.HOSTED : HostingMutation.Effect.TOMBSTONED, LARGE + 1);
                if (state == HostingState.CLEANED) {
                    mutation = mutation.cleaned(LARGE + 2);
                }
                var version = new HostingVersion(catalog.catalogEpoch(), mutation.publishedRevision());
                effect = new AdminStepEffect.Hosting(version, state, mutation);
                actual = new AdminStepVersions.Hosting(version, state);
            }
            var observation = new AdminStepObservation(ticket, nonce, incarnation, 0,
                    AdminStepObservation.EffectState.COMPLETED, true, true, effect, actual, null);
            roundTrip(new AdminGovernancePayload.Inspected(observation));
            roundTrip(new AdminGovernancePayload.Retired(new AdminStepRetirement(UUID.randomUUID(), observation)));
        }
        var observation = new GovernanceObservation(authority, proof.nonce(), cluster, group, issuer,
                incarnation, new AdminStepVersions.Hosting(catalog, HostingState.HOSTED),
                null, false, false, new ReplicaIncarnation(incarnation), membership, proof);
        roundTrip(new AdminGovernancePayload.Observed(observation));
        var observe = request(new AdminGovernanceCommand.Observe(UUID.randomUUID(), 1000));
        assertEquals(observe, AdminRpcCodec.decodeRequest(AdminRpcCodec.encodeRequest(observe)));
    }

    @Test
    void rejectsTamperedInputEnvelopeAndUnrecognizedJsonAlternatives() {
        var intent = intent(issuer, new AdminStepVersions.Membership(7, LARGE, digest, null),
                new AdminStepInput.Membership(AdminStepInput.Change.REMOVE_LEARNER, target, null, false));
        var ticket = AdminStepTicket.issued(intent, 1);
        assertThrows(IllegalArgumentException.class, () -> new AdminRequest(1, cluster, new GroupId("other"),
                new Endpoint("localhost", 1234), new AdminGovernanceCommand.Start(ticket, 1000)));
        byte[] bytes = AdminRpcCodec.encodeRequest(request(new AdminGovernanceCommand.Prepare(intent, 1000)));
        // Corrupt the separately carried digest without touching any action/identity.
        ByteBuffer frame = ByteBuffer.wrap(bytes);
        frame.position(9);
        for (int i = 0; i < 3; i++) {
            frame.position(frame.position() + 4 + frame.getInt(frame.position()));
        }
        frame.position(frame.position() + 4 + 1 + 48);
        bytes[frame.position()] ^= 1;
        assertThrows(IllegalArgumentException.class, () -> AdminRpcCodec.decodeRequest(bytes));
        ByteBuffer jsonFrame = ByteBuffer.allocate(65536);
        AdminObservationCodec.write(jsonFrame, ticket);
        byte[] encoded = Arrays.copyOf(jsonFrame.array(), jsonFrame.position());
        String original = new String(encoded, 8, encoded.length - 8, StandardCharsets.UTF_8);
        assertTrue(original.contains("\"" + LARGE + "\""));
        for (String invalid : List.of(
                original.replace("\"MEMBERSHIP\"", "\"UNRECOGNIZED\""),
                original.replace("\"" + LARGE + "\"", Long.toString(LARGE)),
                original.replace("\"issuerSequence\":\"1\"", "\"issuerSequence\":\"1\",\"issuerSequence\":\"1\""),
                original + "{}",
                original.replace("\"authorityId\":\"" + authority + "\",", ""))) {
            byte[] body = invalid.getBytes(StandardCharsets.UTF_8);
            ByteBuffer changed = ByteBuffer.allocate(body.length + 8).putInt(1).putInt(body.length).put(body);
            changed.flip();
            assertThrows(IllegalArgumentException.class, () -> AdminObservationCodec.read(changed, AdminStepTicket.class));
        }
    }

    private AdminStepIntent intent(NodeId node, AdminStepVersions versions, AdminStepInput input) {
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), cluster, group,
                node, incarnation, versions, input);
    }

    private AdminRequest request(AdminCommand command) {
        return new AdminRequest(1, cluster, group, new Endpoint("localhost", 1234), command);
    }

    private void roundTrip(AdminPayload payload) {
        var response = AdminResponse.observed(1, payload);
        var encoded = AdminRpcCodec.encodeResponse(response);
        assertEquals(7, encoded[0]);
        assertEquals(response, AdminRpcCodec.decodeResponse(encoded));
        malformed(encoded, false);
    }

    private void malformed(byte[] original, boolean request) {
        byte[] legacy = original.clone();
        legacy[0] = 6;
        for (var invalid : List.of(legacy, Arrays.copyOf(original, original.length - 1),
                Arrays.copyOf(original, original.length + 1))) {
            assertThrows(IllegalArgumentException.class,
                    () -> { if (request) AdminRpcCodec.decodeRequest(invalid); else AdminRpcCodec.decodeResponse(invalid); });
        }
    }
}

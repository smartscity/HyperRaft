package io.hyperraft.core.governance;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Projects the closed governed-step schema into canonical protocol values.
 *
 * <p>Every optional field has explicit null presence. These temporary maps are
 * encoding values, never a second owner of step or Membership state.
 */
final class AdminStepCanonical {
    private AdminStepCanonical() {}

    static Map<String, Object> value(AdminStepIntent intent) {
        return Map.of(
                "authorityId", intent.authorityId().toString(),
                "operationId", intent.operationId().toString(),
                "stepId", intent.stepId().toString(),
                "clusterId", intent.clusterId().value(),
                "groupId", intent.groupId().value(),
                "issuerNodeId", intent.issuerNodeId().value(),
                "issuerIncarnation", intent.issuerIncarnation().toString(),
                "action", intent.action().name(),
                "expectedVersions", versions(intent.expectedVersions()),
                "actionInput", input(intent.actionInput()));
    }

    private static Object versions(AdminStepVersions versions) {
        return switch (versions) {
            case AdminStepVersions.Membership membership -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("kind", "MEMBERSHIP");
                value.put("term", Long.toString(membership.term()));
                value.put("configurationLogIndex", Long.toString(membership.configurationLogIndex()));
                value.put("membershipDigest", membership.membershipDigest());
                value.put("targetIncarnation", membership.targetIncarnation() == null
                        ? null : membership.targetIncarnation().value().toString());
                yield value;
            }
            case AdminStepVersions.Hosting hosting -> Map.of(
                    "kind", "HOSTING",
                    "catalogEpoch", hosting.version().catalogEpoch().toString(),
                    "catalogRevision", Long.toString(hosting.version().catalogRevision()),
                    "state", hosting.state().name());
        };
    }

    private static Object input(AdminStepInput input) {
        return switch (input) {
            case AdminStepInput.Membership membership -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("change", membership.change().name());
                value.put("target", membership.target().value());
                value.put("source", membership.source() == null ? null : membership.source().value());
                value.put("retainSourceAsLearner", membership.retainSourceAsLearner());
                yield value;
            }
            case AdminStepInput.Ensure ensure -> Map.of("seed", members(ensure.seed()),
                    "admissionAfterConfigurationIndex", Long.toString(ensure.admissionAfterConfigurationIndex()));
            case AdminStepInput.Destroy destroy -> {
                var removal = destroy.removal();
                yield Map.of(
                        "groupId", removal.groupId().value(),
                        "removedNode", removal.removedNode().value(),
                        "membership", members(new GroupMembershipConfig(
                                removal.membership().configuration().voters(),
                                removal.membership().configuration().learners())),
                        "configurationLogIndex", Long.toString(removal.membership().configurationLogIndex()),
                        "readIndex", Long.toString(removal.readIndex()),
                        "leader", removal.leader().value(),
                        "leaderTerm", Long.toString(removal.leaderTerm()),
                        "confirmation", confirmation(destroy.confirmation()));
            }
        };
    }

    private static Map<String, Object> confirmation(LeadershipConfirmation confirmation) {
        return Map.of(
                "clusterId", confirmation.clusterId().value(),
                "groupId", confirmation.groupId().value(),
                "leaderId", confirmation.leaderId().value(),
                "incarnation", confirmation.incarnation().value().toString(),
                "term", Long.toString(confirmation.term()),
                "configurationLogIndex", Long.toString(confirmation.configurationLogIndex()),
                "configurationDigest", confirmation.configurationDigest(),
                "readIndex", Long.toString(confirmation.readIndex()),
                "nonce", confirmation.nonce().toString());
    }

    private static Map<String, Object> members(GroupMembershipConfig membership) {
        return Map.of("voters", nodes(membership.voters()), "learners", nodes(membership.learners()));
    }

    private static List<String> nodes(Set<NodeId> nodes) {
        return nodes.stream().map(NodeId::value).sorted((left, right) -> Arrays.compareUnsigned(
                left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8))).toList();
    }
}

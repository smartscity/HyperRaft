package io.hyperraft.spring.boot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.Member;
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.model.MembershipRole;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Resolves configured voter sets and the legacy single-group shorthand.
 */
final class GroupPropertiesMapper {
    Map<GroupId, Membership> map(HyperRaftProperties properties, Set<NodeId> nodes) {
        Map<GroupId, Membership> groups = new LinkedHashMap<>();
        List<HyperRaftProperties.Group> configuredGroups = properties.getGroups();
        if (configuredGroups == null || configuredGroups.isEmpty()) {
            if (properties.getGroupId() == null) {
                throw new IllegalArgumentException("at least one Group is required");
            }
            groups.put(new GroupId(properties.getGroupId()), membership(nodes));
        } else {
            if (properties.getGroupId() != null) {
                throw new IllegalArgumentException("configure groups or group-id, not both");
            }
            for (HyperRaftProperties.Group group : configuredGroups) {
                GroupId id = new GroupId(group.getGroupId());
                if (groups.putIfAbsent(id, configuredMembership(group)) != null) {
                    throw new IllegalArgumentException("duplicate Group: " + id);
                }
            }
        }
        return groups;
    }

    private static Membership configuredMembership(HyperRaftProperties.Group group) {
        List<String> voters = group.getVoters();
        if (voters == null || voters.isEmpty()) {
            throw new IllegalArgumentException("Group voters are required: " + group.getGroupId());
        }
        Set<NodeId> voterIds = new LinkedHashSet<>();
        for (String voter : voters) {
            if (!voterIds.add(new NodeId(voter))) {
                throw new IllegalArgumentException("duplicate Group voter: " + voter);
            }
        }
        return membership(voterIds);
    }

    private static Membership membership(Set<NodeId> voters) {
        return Membership.stable(
                0,
                voters.stream()
                        .map(id -> new Member(id, MembershipRole.VOTER))
                        .collect(Collectors.toSet()));
    }
}

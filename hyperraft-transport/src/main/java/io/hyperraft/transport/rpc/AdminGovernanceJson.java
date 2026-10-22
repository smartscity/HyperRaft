package io.hyperraft.transport.rpc;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.core.governance.*;
import io.hyperraft.core.membership.model.*;

/**
 * Maps closed Core alternatives to explicit schema-v1 discriminators in v7 observations.
 *
 * <p>Jackson types stay in the transport adapter; no default class-name typing
 * or caller-selected implementation class is accepted.
 */
final class AdminGovernanceJson {
    private AdminGovernanceJson() {}

    static void configure(ObjectMapper json) {
        json.addMixIn(AdminStepVersions.class, Versions.class);
        json.addMixIn(AdminStepEffect.class, Effect.class);
        json.addMixIn(MembershipConfiguration.class, Configuration.class);
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = AdminStepVersions.Membership.class, name = "MEMBERSHIP"),
        @JsonSubTypes.Type(value = AdminStepVersions.Hosting.class, name = "HOSTING")
    })
    private interface Versions {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = AdminStepEffect.Membership.class, name = "MEMBERSHIP"),
        @JsonSubTypes.Type(value = AdminStepEffect.Hosting.class, name = "HOSTING")
    })
    private interface Effect {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = StableMembership.class, name = "STABLE"),
        @JsonSubTypes.Type(value = JointMembership.class, name = "JOINT")
    })
    private interface Configuration {}
}

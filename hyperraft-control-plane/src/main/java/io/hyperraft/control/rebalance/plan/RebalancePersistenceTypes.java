package io.hyperraft.control.rebalance.plan;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.hyperraft.core.governance.AdminStepEffect;
import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;

/**
 * Defines the closed S2 file-schema alternatives without leaking Jackson into Core.
 */
final class RebalancePersistenceTypes {
    private RebalancePersistenceTypes() {}

    static void configure(ObjectMapper mapper) {
        mapper.addMixIn(AdminStepVersions.class, Versions.class);
        mapper.addMixIn(AdminStepInput.class, Input.class);
        mapper.addMixIn(AdminStepEffect.class, Effect.class);
        mapper.addMixIn(MembershipConfiguration.class, Configuration.class);
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = AdminStepVersions.Membership.class, name = "MEMBERSHIP"),
            @JsonSubTypes.Type(value = AdminStepVersions.Hosting.class, name = "HOSTING")
    })
    private interface Versions {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = AdminStepInput.Membership.class, name = "MEMBERSHIP"),
            @JsonSubTypes.Type(value = AdminStepInput.Ensure.class, name = "ENSURE"),
            @JsonSubTypes.Type(value = AdminStepInput.Destroy.class, name = "DESTROY")
    })
    private interface Input {}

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

# Membership

```java
public enum MembershipChangeType {
    ADD_MEMBER,
    REMOVE_MEMBER,
    PROMOTE_TO_VOTER,
    DEMOTE_TO_LEARNER
}

public record MembershipChange(
        MembershipChangeType type,
        NodeId nodeId
) {}

public interface MembershipTransition {
    Membership toJoint(Membership current, MembershipChange change, long logIndex);
    Membership toStable(Membership joint, long logIndex);
}

public interface MembershipTransitionValidator {
    void validate(Membership current, MembershipChange change);
}

public interface JointQuorum {
    boolean reached(
            Set<NodeId> acknowledged,
            Membership jointMembership);
}
```

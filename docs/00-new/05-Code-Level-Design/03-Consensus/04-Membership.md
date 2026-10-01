# Membership

`MembershipChange` and `MembershipChangeType` are imported from `io.hyperraft.core.membership`; this package defines only transition and quorum behavior.

```java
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

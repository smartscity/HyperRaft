# Membership

`Membership` is imported from `io.hyperraft.core.membership.model`; `MembershipChange` is imported from `io.hyperraft.core.membership.command`, which also owns `MembershipChangeType`. This Consensus package defines only transition and quorum behavior.

```java
import io.hyperraft.core.membership.model.Membership;
import io.hyperraft.core.membership.command.MembershipChange;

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

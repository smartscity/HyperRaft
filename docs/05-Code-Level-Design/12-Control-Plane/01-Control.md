# Control Plane Types

The types below are future management workflow sketches. The Placement Planner
MVP implements only the pure package in [Placement Planner](02-Placement.md);
it does not construct `GroupManagement`, call Client, or execute Membership
changes.

`MembershipChange` is imported from `io.hyperraft.core.membership.command`. Control Plane calls Client and does not depend on Consensus.

```java
import io.hyperraft.core.membership.command.MembershipChange;

public interface AdminApi {
}

public final class HyperRaftCli {
}

public final class ClusterManagement {
    public ClusterManagement(HyperRaftClient client);
}

public final class NodeManagement {
    public NodeManagement(HyperRaftClient client);
}

public final class GroupManagement {
    public GroupManagement(HyperRaftClient client);
}

public final class MembershipManagement {
    public MembershipManagement(HyperRaftClient client);
    public CompletionStage<Void> change(GroupId groupId, MembershipChange change);
}

public final class LeadershipManagement {
    public LeadershipManagement(HyperRaftClient client);
    public CompletionStage<Void> transfer(GroupId groupId, NodeId targetNodeId);
}

public final class DiagnosticsManagement {
    public DiagnosticsManagement(HyperRaftClient client);
}
```

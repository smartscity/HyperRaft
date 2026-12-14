# Desired Placement domain

Placement retains exact 3V+2L. [Topology and protection](06-Topology-And-Protection.md)
defines the opt-in hard constraint for three-zone Groups. Optional soft
labels alone cannot guarantee AZ survival. Learners never contribute votes.

The Control Plane's `GroupPlacementTarget` is a desired location value for one
existing `GroupId`: exactly three Voter NodeIds and two Learner NodeIds, all
distinct. It contains no Leader and no migration action. It is separate from
Core's `GroupMembership`, which remains the actual effective Raft configuration
and may temporarily differ from the target.

`CurrentGroupPlacement` is a caller-supplied, read-only view of where replicas
currently live. It may be derived from actual Membership, but the Planner
cannot update that Membership. `PlacementInput` combines one Cluster's Node
inventory, Group requests, current views, constraints, and the fixed 3V+2L
policy. `PlacementPlan` contains complete targets and reviewable distribution
diagnostics, or the calculation fails atomically with a typed reason.

`NodePlacementState` is an operational observation supplied to one calculation:
ACTIVE accepts a target; DRAINING and UNAVAILABLE do not. It is not another
owner of the Node lifecycle. Optional failure-domain labels are topology
observations, not a new region-policy language. The detailed ranking and
balance envelope are specified in [Placement code-level design](../05-Code-Level-Design/12-Control-Plane/02-Placement.md).

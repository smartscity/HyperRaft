declare namespace API {
  type cancelOperationParams = {
    operationId: string;
  };

  type changeMembershipParams = {
    groupId: string;
  };

  type Cluster = {
    clusterId?: string;
    nodeCount?: number;
    groupCount?: number;
    operations?: number;
    health?: string;
  };

  type drainNodeParams = {
    nodeId: string;
  };

  type executeRebalanceParams = {
    groupId: string;
  };

  type getGroupDiagnosticsParams = {
    groupId: string;
  };

  type getGroupParams = {
    groupId: string;
  };

  type getNodeParams = {
    nodeId: string;
  };

  type getOperationParams = {
    operationId: string;
  };

  type getRebalanceParams = {
    groupId: string;
  };

  type getSnapshotParams = {
    groupId: string;
  };

  type Group = {
    groupId?: string;
    leader?: string;
    membershipKind?: string;
    voters?: string[];
    learners?: string[];
    membershipIndex?: number;
    commitIndex?: number;
    appliedIndex?: number;
    term?: number;
    hostedNodes?: string[];
    replicas?: Replica[];
    membershipChangeInProgress?: boolean;
    snapshot?: Snapshot;
    snapshotAvailability?: string;
  };

  type Health = {
    status?: string;
    clusterId?: string;
  };

  type listGroupsParams = {
    offset?: number;
    limit?: number;
  };

  type listNodesParams = {
    offset?: number;
    limit?: number;
  };

  type listOperationsParams = {
    offset?: number;
    limit?: number;
    nodeId?: string;
    groupId?: string;
    type?: string;
    status?: string;
  };

  type MembershipChange = {
    action:
      | "ADD_LEARNER"
      | "REMOVE_LEARNER"
      | "PROMOTE_LEARNER"
      | "ADD_VOTER"
      | "REMOVE_VOTER"
      | "REPLACE_VOTER";
    target: string;
    source?: string;
    retainSourceAsLearner?: boolean;
  };

  type Node = {
    nodeId?: string;
    endpoint?: string;
    operationalState?: string;
    health?: string;
    hostedGroups?: string[];
    voterCount?: number;
    learnerCount?: number;
    leaderCount?: number;
  };

  type Operation = {
    operationId?: string;
    type?: string;
    resource?: OperationResource;
    principalId?: string;
    submittedAt?: string;
    updatedAt?: string;
    status?: string;
    result?: string;
    failureCode?: string;
    groupsTotal?: number;
    groupsCompleted?: number;
    groupsBlocked?: number;
  };

  type OperationPage = {
    items?: Operation[];
    offset?: number;
    limit?: number;
    total?: number;
  };

  type OperationResource = {
    kind?: string;
    clusterId?: string;
    nodeId?: string;
    groupId?: string;
  };

  type Placement = {
    targets?: PlacementTarget[];
    eligibleNodes?: number;
    groupCount?: number;
    targetReplicaAssignments?: number;
    voterDomainDegradedGroups?: number;
    replicaDomainDegradedGroups?: number;
    offset?: number;
    limit?: number;
    total?: number;
  };

  type PlacementTarget = {
    groupId?: string;
    voters?: string[];
    learners?: string[];
  };

  type previewPlacementParams = {
    offset?: number;
    limit?: number;
    groupId?: string;
  };

  type Rebalance = {
    target?: PlacementTarget;
    phase?: string;
    lastError?: string;
    actual?: { leader?: string; hostedNodes?: string[]; commitIndex?: number };
  };

  type Replica = {
    nodeId?: string;
    available?: boolean;
    hosted?: boolean;
    matchIndex?: number;
  };

  type Snapshot = {
    present?: boolean;
    lastIncludedIndex?: number;
    lastIncludedTerm?: number;
    payloadBytes?: number;
  };

  type StringPage = {
    items?: string[];
    offset?: number;
    limit?: number;
    total?: number;
  };

  type transferLeadershipParams = {
    groupId: string;
  };

  type triggerSnapshotParams = {
    groupId: string;
  };
}

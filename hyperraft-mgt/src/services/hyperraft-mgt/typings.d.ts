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

  type ControlCapabilities = {
    schemaVersion?: number;
    clusterId?: string;
    control?: Record<string, any>;
    nodes?: {
      nodeId?: string;
      availability?: string;
      features?: Record<string, any>;
    }[];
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

  type getGroupReplicaStateParams = {
    groupId: string;
    offset?: number;
    limit?: number;
    viewId?: string;
  };

  type getNodeParams = {
    nodeId: string;
  };

  type getNodeSummaryParams = {
    nodeId: string;
  };

  type getNodeTelemetryParams = {
    nodeId: string;
    offset?: number;
    limit?: number;
    section?: "groups" | "metrics";
    prefix?: string;
  };

  type getOperationHistoryParams = {
    operationId: string;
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
    leader?: string | null;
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
    snapshot?: Snapshot | null;
    snapshotAvailability?: string;
  };

  type GroupReplicaState = {
    schemaVersion?: 1;
    clusterId?: string;
    groupId?: string;
    viewId?: string;
    observedAt?: string;
    ageMillis?: number | null;
    stale?: boolean;
    coverage?: {
      expected?: number | null;
      received?: number | null;
      unsupported?: number | null;
      unavailable?: number | null;
    };
    membership?: {
      kind?: string;
      configurationLogIndex?: string | null;
      configurationDigest?: string | null;
      committed?: boolean | null;
    };
    leader?: {
      nodeId?: string | null;
      term?: string | null;
      evidence?: string;
    };
    transferAdmission?: {
      status?: string;
      reason?: string;
      blockingOperationId?: string | null;
    };
    replicas?: ReplicaState[];
    offset?: number;
    limit?: number;
    total?: number;
  };

  type GroupSummary = {
    groupId?: string;
    leader?: string | null;
    term?: number | null;
    commitIndex?: number | null;
    appliedIndex?: number | null;
    membershipKind?: string | null;
    voterCount?: number | null;
    learnerCount?: number | null;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
    complete?: boolean;
    membershipCommitted?: boolean;
    stale?: boolean;
    observedAt?: string | null;
    respondingNodes?: number;
    configuredNodes?: number;
  };

  type GroupSummaryPage = {
    sampledAt?: string;
    refreshing?: boolean;
    completeGroupInventory?: boolean;
    configuredGroups?: number;
    observedGroups?: number;
    freshGroups?: number;
    countsComplete?: boolean;
    items?: GroupSummary[];
    total?: number;
    offset?: number;
    limit?: number;
  };

  type Health = {
    status?: string;
    clusterId?: string;
  };

  type InventorySummary = {
    sampledAt?: string;
    refreshing?: boolean;
    completeGroupInventory?: boolean;
    configuredGroups?: number;
    observedGroups?: number;
    freshGroups?: number;
    countsComplete?: boolean;
    clusterId?: string;
    nodeCount?: number;
    groupCount?: number;
    leaderCount?: number | null;
    voterCount?: number | null;
    learnerCount?: number | null;
    unhealthyGroups?: number | null;
    unknownGroups?: number;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
  };

  type listGroupsParams = {
    offset?: number;
    limit?: number;
  };

  type listGroupSummariesParams = {
    offset?: number;
    limit?: number;
    search?: string;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
    membership?: string;
    leader?: string;
    sortField?: string;
    sortOrder?: "asc" | "desc";
  };

  type listNodesParams = {
    offset?: number;
    limit?: number;
  };

  type listNodeSummariesParams = {
    offset?: number;
    limit?: number;
    search?: string;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
    state?: string;
    sortField?: string;
    sortOrder?: "asc" | "desc";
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

  type NodeSummary = {
    nodeId?: string;
    endpoint?: string;
    operationalState?: string;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
    groupCount?: number | null;
    voterCount?: number | null;
    learnerCount?: number | null;
    leaderCount?: number | null;
  };

  type NodeSummaryDetail = {
    sampledAt?: string;
    refreshing?: boolean;
    completeGroupInventory?: boolean;
    configuredGroups?: number;
    observedGroups?: number;
    freshGroups?: number;
    countsComplete?: boolean;
    node?: NodeSummary;
  };

  type NodeSummaryPage = {
    sampledAt?: string;
    refreshing?: boolean;
    completeGroupInventory?: boolean;
    configuredGroups?: number;
    observedGroups?: number;
    freshGroups?: number;
    countsComplete?: boolean;
    items?: NodeSummary[];
    total?: number;
    offset?: number;
    limit?: number;
  };

  type Operation = {
    operationId?: string;
    type?: string;
    resource?: OperationResource;
    principalId?: string;
    submittedAt?: string;
    updatedAt?: string;
    status?: string;
    result?: string | null;
    failureCode?: string | null;
    groupsTotal?: number;
    groupsCompleted?: number;
    groupsBlocked?: number;
  };

  type OperationEvent = {
    sequence?: number;
    at?: string;
    kind?: string;
    status?: string;
    groupId?: string | null;
    phase?: string | null;
    failureCode?: string | null;
    groupsTotal?: number;
    groupsCompleted?: number;
    groupsBlocked?: number;
  };

  type OperationHistory = {
    events?: OperationEvent[];
    discardedEvents?: number;
    recovered?: boolean;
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
    lastError?: string | null;
    actual?: {
      leader?: string;
      hostedNodes?: string[];
      commitIndex?: number;
    } | null;
  };

  type Replica = {
    nodeId?: string;
    available?: boolean;
    hosted?: boolean;
    matchIndex?: number;
  };

  type ReplicaCatchUp = {
    phase?: "SNAPSHOT_INSTALLING" | "LOG_CATCHING_UP" | "CAUGHT_UP" | "UNKNOWN";
    reason?: string;
    sourceNodeId?: string | null;
    sourceTerm?: string | null;
    barrierIndex?: string | null;
    matchIndex?: string | null;
    commitIndex?: string | null;
    appliedIndex?: string | null;
    observedAt?: string | null;
    samples?: ReplicaSampleSource[];
    durability?: string;
  };

  type ReplicaSampleSource = {
    component?: string;
    nodeId?: string;
    incarnation?: string;
    sampleRevision?: string | null;
    observedAt?: string | null;
    ageMillis?: number | null;
  };

  type ReplicaState = {
    nodeId?: string;
    incarnation?: string | null;
    sampleRevision?: string | null;
    observedAt?: string | null;
    sourceAgeMillis?: number | null;
    role?: "LEARNER" | "FOLLOWER" | "CANDIDATE" | "LEADER" | "UNKNOWN";
    lifecycle?: string;
    availability?: string;
    reason?: string;
    term?: string | null;
    configurationLogIndex?: string | null;
    configurationDigest?: string | null;
    eligibility?: { voter?: boolean | null; campaignEligible?: boolean | null };
    election?: {
      phase?: string;
      round?: string | null;
      votedFor?: string | null;
      elapsedMillis?: number | null;
    };
    catchUp?: ReplicaCatchUp;
    readiness?: { status?: string; reason?: string };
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

  type TelemetryGroup = {
    groupId?: string;
    role?: string;
    leaderId?: string | null;
    term?: number;
    lastLogIndex?: number;
    commitIndex?: number;
    running?: boolean;
    failed?: boolean;
  };

  type TelemetryMetric = {
    name?: string;
    labels?: Record<string, any>;
    value?: string;
  };

  type TelemetryPage = {
    nodeId?: string;
    collectedAt?: string;
    availability?: string;
    health?: "HEALTHY" | "DEGRADED" | "UNHEALTHY" | "UNKNOWN";
    metricsTruncated?: boolean;
    offset?: number;
    limit?: number;
    total?: number;
    groups?: TelemetryGroup[];
    metrics?: TelemetryMetric[];
  };

  type transferLeadershipParams = {
    groupId: string;
  };

  type triggerSnapshotParams = {
    groupId: string;
  };
}

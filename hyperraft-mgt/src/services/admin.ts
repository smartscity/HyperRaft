import generated from "./hyperraft-mgt";
import { pageParams, toPage } from "./pagination";
import { prepareAndExecute } from "./leadership";

const pendingKeys = new Map<string, string>();

async function mutate<T extends API.Operation>(
	identity: readonly unknown[],
	call: (options: { headers: { "Idempotency-Key": string } }) => Promise<T>,
) {
	const scope = JSON.stringify(identity);
	let key = pendingKeys.get(scope);
	if (!key) {
		if (pendingKeys.size >= 128) throw new Error("MUTATION_RETRY_CAPACITY");
		key = crypto.randomUUID();
		pendingKeys.set(scope, key);
	}
	const result = await call({ headers: { "Idempotency-Key": key } });
	if (result.operationId) pendingKeys.delete(scope);
	return result;
}

export const admin = {
	capabilities: (groupId?: string) =>
		generated.getCapabilities.getCapabilities({ groupId }),
	async replicaState(groupId: string) {
		const params = {
			groupId: encodeURIComponent(groupId),
			offset: 0,
			limit: 100,
		};
		const first =
			await generated.getGroupReplicaState.getGroupReplicaState(params);
		if (
			first.schemaVersion !== 1 ||
			first.total == null ||
			first.total > 256 ||
			!first.viewId
		) {
			throw new Error("INVALID_REPLICA_STATE");
		}
		const replicas = [...(first.replicas || [])];
		for (let offset = 100; offset < first.total; offset += 100) {
			const page = await generated.getGroupReplicaState.getGroupReplicaState({
				...params,
				offset,
				viewId: first.viewId,
			});
			if (page.viewId !== first.viewId || page.total !== first.total) {
				throw new Error("VIEW_EXPIRED");
			}
			replicas.push(...(page.replicas || []));
		}
		if (
			replicas.length !== first.total ||
			new Set(replicas.map((row) => row.nodeId)).size !== replicas.length
		) {
			throw new Error("INVALID_REPLICA_STATE");
		}
		return { ...first, replicas };
	},
	cluster: () => generated.getCluster.getCluster(),
	nodeSummary: (nodeId: string) =>
		generated.getNodeSummary.getNodeSummary({
			nodeId: encodeURIComponent(nodeId),
		}),
	summary: () => generated.getInventorySummary.getInventorySummary(),
	nodeSummaries: (params: API.listNodeSummariesParams) =>
		generated.listNodeSummaries.listNodeSummaries(params),
	groupSummaries: (params: API.listGroupSummariesParams) =>
		generated.listGroupSummaries.listGroupSummaries(params),
	operationHistory: (operationId: string) =>
		generated.getOperationHistory.getOperationHistory({ operationId }),
	nodeTelemetry: (
		nodeId: string,
		section: "groups" | "metrics",
		current = 1,
		pageSize = 20,
		prefix = "all",
	) =>
		generated.getNodeTelemetry.getNodeTelemetry({
			nodeId: encodeURIComponent(nodeId),
			section,
			prefix,
			...pageParams(current, pageSize),
		}),
	health: () => generated.getHealth.getHealth(),
	async nodes(current = 1, pageSize = 20) {
		return toPage(
			await generated.listNodes.listNodes(pageParams(current, pageSize)),
			current,
			pageSize,
		);
	},
	node: (nodeId: string) =>
		generated.getNode.getNode({ nodeId: encodeURIComponent(nodeId) }),
	drain: (nodeId: string) =>
		mutate(
			["NODE_DRAIN", nodeId],
			(options) =>
				generated.drainNode.drainNode(
					{ nodeId: encodeURIComponent(nodeId) },
					options,
				) as Promise<API.Operation>,
		),
	async groups(current = 1, pageSize = 20) {
		return toPage(
			await generated.listGroups.listGroups(pageParams(current, pageSize)),
			current,
			pageSize,
		);
	},
	group: (groupId: string) =>
		generated.getGroup.getGroup({ groupId: encodeURIComponent(groupId) }),
	changeMembership: (groupId: string, change: API.MembershipChange) =>
		mutate(
			[
				"MEMBERSHIP_CHANGE",
				groupId,
				change.action,
				change.target,
				change.source,
				change.retainSourceAsLearner,
			],
			(options) =>
				generated.changeMembership.changeMembership(
					{ groupId: encodeURIComponent(groupId) },
					change,
					options,
				) as Promise<API.Operation>,
		),
	transfer: (groupId: string, target: string) =>
		prepareAndExecute({
			prepare: () =>
				mutate(
					["LEADERSHIP_TRANSFER", groupId, target],
					(options) =>
						generated.prepareLeadershipTransfer.prepareLeadershipTransfer(
							{ groupId: encodeURIComponent(groupId) },
							{ target },
							options,
						) as Promise<API.LeadershipOperation>,
				),
			read: (operationId) => admin.leadership(operationId),
			execute: (operationId) => admin.executeTransfer(operationId),
		}),
	leadership: (operationId: string) =>
		generated.getLeadershipTransfer.getLeadershipTransfer({ operationId }),
	executeTransfer: (operationId: string) =>
		mutate(
			["EXECUTE_TRANSFER", operationId],
			(options) =>
				generated.executeLeadershipTransfer.executeLeadershipTransfer(
					{ operationId },
					{},
					options,
				) as Promise<API.LeadershipOperation>,
		),
	recoverLeadership: (
		operationId: string,
		mode: API.TransferRecoveryRequest["mode"],
		expectedRevision?: string,
	) =>
		mutate(
			["RECOVER_LEADERSHIP", operationId, mode, expectedRevision],
			(options) =>
				generated.recoverLeadershipTransfer.recoverLeadershipTransfer(
					{ operationId },
					{ mode, expectedRevision },
					options,
				) as Promise<API.LeadershipOperation>,
		),
	snapshot: (groupId: string) =>
		generated.getSnapshot.getSnapshot({ groupId: encodeURIComponent(groupId) }),
	triggerSnapshot: (groupId: string) =>
		mutate(
			["SNAPSHOT_CAPTURE", groupId],
			(options) =>
				generated.triggerSnapshot.triggerSnapshot(
					{ groupId: encodeURIComponent(groupId) },
					options,
				) as Promise<API.Operation>,
		),
	placement: (current = 1, pageSize = 20, groupId?: string) =>
		generated.previewPlacement.previewPlacement({
			...pageParams(current, pageSize),
			groupId,
		}),
	rebalance: (groupId: string) =>
		generated.getRebalance.getRebalance(
			{
				groupId: encodeURIComponent(groupId),
			},
			{ skipErrorHandler: true },
		),
	executeRebalance: (groupId: string) =>
		mutate(
			["REBALANCE", groupId],
			(options) =>
				generated.executeRebalance.executeRebalance(
					{ groupId: encodeURIComponent(groupId) },
					options,
				) as Promise<API.Operation>,
		),
	async operations(
		current = 1,
		pageSize = 20,
		filters: {
			nodeId?: string;
			groupId?: string;
			type?: string;
			status?: string;
		} = {},
	) {
		const result = await generated.listOperations.listOperations({
			...pageParams(current, pageSize),
			...filters,
		});
		return toPage(result, current, pageSize);
	},
	operation: (operationId: string) =>
		generated.getOperation.getOperation({ operationId }),
	cancel: (operationId: string) =>
		generated.cancelOperation.cancelOperation(
			{
				operationId,
			},
			{},
		) as Promise<API.Operation>,
	diagnostics: (groupId: string) =>
		generated.getGroupDiagnostics.getGroupDiagnostics({
			groupId: encodeURIComponent(groupId),
		}),
};

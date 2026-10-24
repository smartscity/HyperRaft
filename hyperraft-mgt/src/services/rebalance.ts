import generated from "./hyperraft-mgt";

const options = (key: string) => ({ headers: { "Idempotency-Key": key } });

/** A lost execute response permits a lookup of the saved binding, never an automatic second POST. */
export async function executeWithLookup(ports: {
	execute: () => Promise<API.Operation>;
	plan: () => Promise<API.RebalancePlan>;
	operation: (id: string) => Promise<API.Operation>;
}): Promise<API.Operation> {
	try {
		return await ports.execute();
	} catch (failure) {
		const plan = await ports.plan();
		if (!plan.operationId) throw failure;
		return ports.operation(plan.operationId);
	}
}

/** Keeps typed rejection details while treating transport failures as an unknown outcome. */
export function rebalanceFailure(error: unknown): API.RebalanceFailure {
	const data = (error as { response?: { data?: API.RebalanceFailure } })
		?.response?.data;
	return data && typeof data.code === "string"
		? data
		: { code: "UNKNOWN_REQUEST_OUTCOME" };
}

export const rebalancePlans = {
	create: (request: API.RebalanceCreate, key: string) =>
		generated.createRebalancePlan.createRebalancePlan(request, options(key)),
	get: (planId: string) =>
		generated.getRebalancePlan.getRebalancePlan({ planId }),
	groups: (planId: string, offset = 0, limit = 50) =>
		generated.getRebalancePlanGroups.getRebalancePlanGroups({
			planId,
			offset,
			limit,
		}),
	nodes: (planId: string, offset = 0, limit = 50) =>
		generated.getRebalancePlanNodes.getRebalancePlanNodes({
			planId,
			offset,
			limit,
		}),
	execute: (plan: API.RebalancePlan, key: string) =>
		executeWithLookup({
			execute: () =>
				generated.executeRebalancePlan.executeRebalancePlan(
					{ planId: plan.planId },
					{ planRevision: plan.planRevision, digest: plan.digest },
					options(key),
				),
			plan: () => rebalancePlans.get(plan.planId),
			operation: (operationId) =>
				generated.getOperation.getOperation({ operationId }),
		}),
	recover: (
		operationId: string,
		action: API.RebalanceRecoveryRequest["action"],
		revision: string,
		key: string,
	) =>
		generated.recoverRebalance.recoverRebalance(
			{ operationId },
			{ action, expectedOperationRevision: revision },
			options(key),
		),
	cancel: (operationId: string, revision: string, key: string) =>
		generated.cancelOperation.cancelOperation(
			{ operationId },
			{ expectedOperationRevision: revision },
			options(key),
		),
	operationGroups: (
		operationId: string,
		operationRevision: string,
		offset = 0,
		limit = 50,
	) =>
		generated.getRebalanceOperationGroups.getRebalanceOperationGroups({
			operationId,
			operationRevision,
			offset,
			limit,
		}),
};

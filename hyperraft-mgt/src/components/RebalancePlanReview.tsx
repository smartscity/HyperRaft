import { ProCard, ProDescriptions, ProTable } from "@ant-design/pro-components";
import { useQuery } from "@tanstack/react-query";
import { history, useIntl } from "@umijs/max";
import { Alert, Button, Modal, Space } from "antd";
import ApiState from "./ApiState";
import ResourceId from "./ResourceId";
import RebalanceConflictNotice from "./RebalanceConflictNotice";
import { useState } from "react";
import { rebalancePlans, rebalanceFailure } from "@/services/rebalance";

/** Reads one stored preview; executing it always carries that exact plan revision and digest. */
export default function RebalancePlanReview({ planId }: { planId: string }) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const query = useQuery({
		queryKey: ["rebalance-plan", planId],
		queryFn: () => rebalancePlans.get(planId),
		retry: false,
	});
	const plan = query.data;
	const [failure, setFailure] = useState<API.RebalanceFailure | null>(null);
	const execute = () => {
		if (!plan) return;
		const key = crypto.randomUUID();
		Modal.confirm({
			title: t("rebalance.saved.execute"),
			content: (
				<Space direction="vertical">
					<span>{t("rebalance.saved.confirm")}</span>
					<ResourceId value={planId} />
					<span>{plan.scope.join(", ")}</span>
				</Space>
			),
			okText: t("common.confirm"),
			cancelText: t("common.cancel"),
			onOk: async () => {
				try {
					const operation = await rebalancePlans.execute(plan, key);
					if (!operation.operationId) throw new Error("MISSING_OPERATION_ID");
					history.push(`/operations/${operation.operationId}`);
				} catch (error) {
					setFailure(rebalanceFailure(error));
				} finally {
					await query.refetch();
				}
			},
		});
	};
	return (
		<ApiState
			loading={query.isLoading}
			error={query.error}
			retry={() => query.refetch()}
		>
			{plan && (
				<Space direction="vertical" size="large" style={{ width: "100%" }}>
					<RebalanceConflictNotice failure={failure} />
					{failure && (
						<Button
							onClick={() =>
								history.push(
									plan.scope.length === 1
										? `/rebalance?groupId=${encodeURIComponent(plan.scope[0])}`
										: "/rebalance",
								)
							}
						>
							{t("rebalance.conflict.newPreview")}
						</Button>
					)}
					<Alert
						showIcon
						type={plan.eligibility === "EXECUTABLE" ? "info" : "warning"}
						message={t("rebalance.saved.fixed")}
						description={
							plan.blockers.length
								? plan.blockers.join(" · ")
								: t("rebalance.saved.impact")
						}
					/>
					<ProCard>
						<ProDescriptions
							column={{ xs: 1, sm: 1, md: 2 }}
							dataSource={plan}
							columns={[
								{
									title: t("rebalance.saved.id"),
									dataIndex: "planId",
									render: (_, row) => <ResourceId value={row.planId} />,
								},
								{
									title: t("rebalance.saved.scope"),
									dataIndex: "scope",
									render: (_, row) => row.scope.join(", "),
								},
								{
									title: t("rebalance.saved.expires"),
									dataIndex: "expiresAt",
									render: (_, row) =>
										new Date(Number(row.expiresAt)).toLocaleString(),
								},
								{
									title: t("rebalance.saved.cost"),
									render: () => t("rebalance.saved.unknownCost"),
								},
								{
									title: t("rebalance.saved.digest"),
									dataIndex: "digest",
									render: (_, row) => (
										<span
											className="mgt-mono"
											style={{ overflowWrap: "anywhere" }}
										>
											{row.digest}
										</span>
									),
								},
								{
									title: t("rebalance.saved.budget"),
									render: (_, row) =>
										`${row.executionBudget.totalMillis} ms · ${row.executionBudget.observationsPerStage} ${t("rebalance.saved.observations")}`,
								},
							]}
						/>
					</ProCard>
					<ProTable<API.RebalancePlanGroup>
						key={`groups-${planId}`}
						headerTitle={t("rebalance.saved.groupEffects")}
						rowKey="groupId"
						search={false}
						options={false}
						scroll={{ x: 1050 }}
						pagination={{
							defaultPageSize: 20,
							pageSizeOptions: [20, 50, 100],
							showSizeChanger: true,
						}}
						request={async ({ current = 1, pageSize = 20 }) => {
							const result = await rebalancePlans.groups(
								planId,
								(current - 1) * pageSize,
								pageSize,
							);
							return {
								data: result.items,
								total: Number(result.total),
								success: true,
							};
						}}
						columns={[
							{ title: t("common.group"), dataIndex: "groupId" },
							{
								title: `${t("common.actual")} · ${t("common.voters")}`,
								render: (_, row) => row.before?.voters.join(", ") || "—",
							},
							{
								title: `${t("common.desired")} · ${t("common.voters")}`,
								render: (_, row) => row.target.voters.join(", "),
							},
							{
								title: `${t("common.actual")} → ${t("common.desired")} · ${t("common.learners")}`,
								render: (_, row) =>
									`${row.before?.learners.join(", ") || "—"} → ${row.target.learners.join(", ") || "—"}`,
							},
							{
								title: t("rebalance.saved.prepare"),
								render: (_, row) => row.target.prepareNodes.join(", ") || "—",
							},
							{
								title: t("rebalance.saved.cleanup"),
								render: (_, row) => row.target.cleanupNodes.join(", ") || "—",
							},
							{
								title: t("rebalance.saved.peak"),
								render: (_, row) => row.target.temporaryHostedPeak,
							},
							{
								title: t("rebalance.saved.transfer"),
								render: (_, row) =>
									`${row.target.transferPolicy.maximum} · ${row.target.transferPolicy.candidates.join(", ") || "—"}`,
							},
						]}
					/>
					<ProTable<API.RebalancePlanNode>
						key={`nodes-${planId}`}
						headerTitle={t("rebalance.saved.nodeEffects")}
						rowKey={(row) => row.effect.nodeId}
						search={false}
						options={false}
						scroll={{ x: 800 }}
						pagination={{
							defaultPageSize: 20,
							pageSizeOptions: [20, 50, 100],
							showSizeChanger: true,
						}}
						request={async ({ current = 1, pageSize = 20 }) => {
							const result = await rebalancePlans.nodes(
								planId,
								(current - 1) * pageSize,
								pageSize,
							);
							return {
								data: result.items,
								total: Number(result.total),
								success: true,
							};
						}}
						columns={[
							{
								title: t("common.node"),
								render: (_, row) => row.effect.nodeId,
							},
							{
								title: t("common.voters"),
								render: (_, row) =>
									`${row.effect.beforeVoters} → ${row.effect.afterVoters} (${row.effect.voterDelta})`,
							},
							{
								title: t("common.learners"),
								render: (_, row) =>
									`${row.effect.beforeLearners} → ${row.effect.afterLearners} (${row.effect.learnerDelta})`,
							},
							{
								title: t("common.replicas"),
								render: (_, row) =>
									`${row.effect.beforeHosted} → ${row.effect.afterHosted} (${row.effect.hostedDelta})`,
							},
							{
								title: t("rebalance.saved.peak"),
								render: (_, row) => row.effect.temporaryHostedPeak,
							},
							{
								title: t("common.updated"),
								render: (_, row) =>
									new Date(Number(row.dependency.observedAt)).toLocaleString(),
							},
						]}
					/>
					<Space wrap>
						<Button onClick={() => query.refetch()}>
							{t("leadership.refresh")}
						</Button>
						{plan.operationId ? (
							<Button
								type="primary"
								onClick={() => history.push(`/operations/${plan.operationId}`)}
							>
								{t("common.operation")}
							</Button>
						) : (
							<Button
								type="primary"
								disabled={
									failure?.code === "REPLAN_REQUIRED" ||
									plan.eligibility !== "EXECUTABLE" ||
									Number(plan.expiresAt) <= Date.now()
								}
								onClick={execute}
							>
								{t("rebalance.saved.execute")}
							</Button>
						)}
					</Space>
				</Space>
			)}
		</ApiState>
	);
}

import { ProCard, ProDescriptions, ProTable } from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { Alert, Button, Modal, Space } from "antd";
import RebalanceConflictNotice from "./RebalanceConflictNotice";
import ResourceId from "./ResourceId";
import StatusTag from "./StatusTag";
import { rebalancePlans } from "@/services/rebalance";

/** All recovery actions require a user click and the displayed operation revision. */
export default function RebalanceOperationPanel({
	operation,
	refresh,
}: {
	operation: API.Operation;
	refresh: () => Promise<unknown>;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const detail = operation.rebalance;
	const operationId = operation.operationId;
	if (!detail || !operationId) return null;
	const recover = (action: API.RebalanceRecoveryRequest["action"]) => {
		const key = crypto.randomUUID();
		Modal.confirm({
			title: t(`rebalance.recovery.${action}`),
			content: t(`rebalance.recovery.${action}.notice`),
			okText: t("common.confirm"),
			cancelText: t("common.cancel"),
			onOk: async () => {
				try {
					await rebalancePlans.recover(
						operationId,
						action,
						detail.operationRevision,
						key,
					);
				} finally {
					await refresh();
				}
			},
		});
	};
	return (
		<Space direction="vertical" size="large" style={{ width: "100%" }}>
			<RebalanceConflictNotice
				failure={
					detail.conflict
						? { code: "REPLAN_REQUIRED", conflict: detail.conflict }
						: null
				}
			/>
			<ProCard title={t("rebalance.recovery.title")}>
				<Space direction="vertical" size="middle" style={{ width: "100%" }}>
					<Alert
						showIcon
						type={detail.admission === "HELD" ? "warning" : "info"}
						message={t(`rebalance.recovery.${detail.admission}`)}
						description={t("rebalance.recovery.admissionNotice")}
					/>
					<ProDescriptions
						column={{ xs: 1, sm: 1, md: 2 }}
						dataSource={detail}
						columns={[
							{
								title: t("rebalance.saved.id"),
								render: (_, row) => (
									<a href={`/rebalance?planId=${row.planId}`}>
										<ResourceId value={row.planId} />
									</a>
								),
							},
							{
								title: t("rebalance.recovery.revision"),
								dataIndex: "operationRevision",
							},
							{ title: t("common.phase"), dataIndex: "phase" },
							{ title: t("common.group"), dataIndex: "currentGroup" },
							{ title: t("leadership.reason"), dataIndex: "reason" },
							{
								title: t("rebalance.recovery.history"),
								render: (_, row) =>
									t(`rebalance.recovery.${row.historicalOutcome}`),
							},
							{
								title: t("rebalance.recovery.step"),
								render: (_, row) =>
									`${row.unresolvedStep.kind} · ${row.unresolvedStep.action || row.unresolvedStep.change || "—"}`,
							},
							{
								title: t("rebalance.recovery.owner"),
								render: (_, row) => row.unresolvedStep.owner || "—",
							},
							{
								title: t("common.target"),
								render: (_, row) => row.unresolvedStep.target || "—",
							},
							{
								title: t("rebalance.recovery.send"),
								render: (_, row) => row.unresolvedStep.sendState || "—",
							},
							{
								title: t("rebalance.recovery.barrier"),
								render: (_, row) => row.unresolvedStep.barrier || "—",
							},
							{
								title: t("rebalance.recovery.attempt"),
								render: (_, row) =>
									`${row.recovery.attempt.number} · ${row.recovery.attempt.mode} · ${row.recovery.attempt.elapsedMillis} ms`,
							},
						]}
					/>
					{detail.unresolvedStep.childOperationId && (
						<a href={`/operations/${detail.unresolvedStep.childOperationId}`}>
							{t("rebalance.recovery.child")}
						</a>
					)}
					<Space wrap>
						<Button onClick={() => refresh()}>{t("leadership.refresh")}</Button>
						{(["CHECK", "RETIRE", "RESUME", "CLOSE"] as const).map((action) => (
							<Button
								key={action}
								disabled={
									detail.recovery.active ||
									!detail.recovery.actions.includes(action)
								}
								onClick={() => recover(action)}
							>
								{t(`rebalance.recovery.${action}`)}
							</Button>
						))}
					</Space>
				</Space>
			</ProCard>
			<ProTable<API.RebalanceOperationGroup>
				headerTitle={t("rebalance.recovery.effects")}
				rowKey="groupId"
				search={false}
				options={{ reload: true }}
				scroll={{ x: 900 }}
				params={{ operationRevision: detail.operationRevision }}
				pagination={{
					defaultPageSize: 20,
					pageSizeOptions: [20, 50, 100],
					showSizeChanger: true,
				}}
				request={async ({ current = 1, pageSize = 20, operationRevision }) => {
					const page = await rebalancePlans.operationGroups(
						operationId,
						operationRevision,
						(current - 1) * pageSize,
						pageSize,
					);
					return { data: page.items, total: Number(page.total), success: true };
				}}
				columns={[
					{ title: t("common.group"), dataIndex: "groupId" },
					{
						title: t("common.status"),
						render: (_, row) => <StatusTag value={row.state} />,
					},
					{
						title: `${t("common.desired")} · ${t("common.voters")}`,
						render: (_, row) => row.expected.voters.join(", "),
					},
					{
						title: `${t("common.actual")} · ${t("common.voters")}`,
						render: (_, row) =>
							row.actual
								? row.actual.voters.join(", ") || "—"
								: t("rebalance.recovery.notObserved"),
					},
					{
						title: `${t("common.desired")} · ${t("common.learners")}`,
						render: (_, row) => row.expected.learners.join(", ") || "—",
					},
					{
						title: `${t("common.actual")} · ${t("common.learners")}`,
						render: (_, row) =>
							row.actual
								? row.actual.learners.join(", ") || "—"
								: t("rebalance.recovery.notObserved"),
					},
					{
						title: t("common.updated"),
						render: (_, row) =>
							row.actual
								? new Date(Number(row.actual.observedAt)).toLocaleString()
								: "—",
					},
				]}
			/>
		</Space>
	);
}

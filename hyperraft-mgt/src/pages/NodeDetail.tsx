import {
	PageContainer,
	ProCard,
	ProDescriptions,
	ProTable,
} from "@ant-design/pro-components";
import { useIntl, useParams } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Tabs } from "antd";
import ApiState from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
import InventoryCoverage from "@/components/InventoryCoverage";
import NodeTelemetryPanel from "@/components/NodeTelemetryPanel";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

export default function NodeDetail() {
	const { nodeId = "" } = useParams<{ nodeId: string }>();
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const confirm = useConfirmMutation();
	const query = useQuery({
		queryKey: ["node", nodeId],
		queryFn: () => admin.node(nodeId),
		enabled: !!nodeId,
		refetchInterval: 10_000,
	});
	const summary = useQuery({
		queryKey: ["node-summary", nodeId],
		queryFn: () => admin.nodeSummary(nodeId),
		enabled: !!nodeId,
		refetchInterval: 5_000,
	});
	const capabilities = useQuery({
		queryKey: ["control-capabilities"],
		queryFn: () => admin.capabilities(),
		retry: false,
	});
	return (
		<PageContainer
			title={t("nodes.detail")}
			subTitle={nodeId}
			extra={[
				<Button
					key="drain"
					danger
					disabled={
						summary.data?.node?.operationalState === "DRAINING" ||
						capabilities.data?.control?.["rebalance-plan-v1"] === "SUPPORTED"
					}
					onClick={() =>
						confirm(
							intl.formatMessage({ id: "nodes.drainConfirm" }, { nodeId }),
							t("nodes.drainNotice"),
							() => admin.drain(nodeId),
						)
					}
				>
					{t("nodes.drain")}
				</Button>,
			]}
		>
			{capabilities.data?.control?.["rebalance-plan-v1"] === "SUPPORTED" && (
				<Alert
					style={{ marginBottom: 20 }}
					type="info"
					showIcon
					message={t("rebalance.saved.legacyPaused")}
					action={
						<Button href="/rebalance">{t("rebalance.saved.create")}</Button>
					}
				/>
			)}
			<Tabs
				items={[
					{
						key: "overview",
						label: t("menu.overview"),
						children: (
							<ProCard>
								<ApiState
									loading={summary.isLoading}
									error={summary.error}
									retry={() => summary.refetch()}
								>
									<ProDescriptions
										column={2}
										dataSource={summary.data?.node}
										columns={[
											{
												title: t("common.nodeId"),
												dataIndex: "nodeId",
												render: (_, row) => <ResourceId value={row.nodeId} />,
											},
											{ title: t("common.endpoint"), dataIndex: "endpoint" },
											{
												title: t("nodes.operational"),
												dataIndex: "operationalState",
												render: (_, row) => (
													<StatusTag value={row.operationalState} />
												),
											},
											{
												title: t("common.health"),
												dataIndex: "health",
												render: (_, row) => <StatusTag value={row.health} />,
											},
											{ title: t("nodes.voterCount"), dataIndex: "voterCount" },
											{
												title: t("nodes.learnerCount"),
												dataIndex: "learnerCount",
											},
											{
												title: t("nodes.leaderCount"),
												dataIndex: "leaderCount",
											},
											{
												title: t("nodes.hosted"),
												dataIndex: "groupCount",
											},
										]}
									/>
									<InventoryCoverage data={summary.data} />
								</ApiState>
							</ProCard>
						),
					},
					{
						key: "groups",
						label: t("nodes.hosted"),
						children: (
							<ProCard>
								<ApiState
									loading={query.isLoading}
									error={query.error}
									retry={() => query.refetch()}
								>
									<ProTable<{ groupId: string }>
										rowKey="groupId"
										search={false}
										options={false}
										pagination={{
											defaultPageSize: 20,
											pageSizeOptions: [20, 50, 100],
											showSizeChanger: true,
										}}
										dataSource={(query.data?.hostedGroups || []).map(
											(groupId) => ({ groupId }),
										)}
										columns={[
											{
												title: t("common.groupId"),
												dataIndex: "groupId",
												render: (_, row) => (
													<a
														href={`/groups/${encodeURIComponent(row.groupId)}`}
													>
														{row.groupId}
													</a>
												),
											},
										]}
									/>
								</ApiState>
							</ProCard>
						),
					},
					{
						key: "operations",
						label: t("menu.operations"),
						children: (
							<ProTable<API.Operation>
								scroll={{ x: 650 }}
								rowKey="operationId"
								search={false}
								options={{ reload: true }}
								pagination={{
									defaultPageSize: 20,
									pageSizeOptions: [20, 50, 100],
									showSizeChanger: true,
								}}
								request={async (params) => {
									const page = await admin.operations(
										params.current,
										params.pageSize,
										{ nodeId },
									);
									return {
										data: page.items,
										total: page.total,
										success: true,
									};
								}}
								columns={[
									{
										title: t("common.operation"),
										dataIndex: "operationId",
										render: (_, row) => (
											<a href={`/operations/${row.operationId}`}>
												{row.operationId}
											</a>
										),
									},
									{
										title: t("common.status"),
										dataIndex: "status",
										render: (_, row) => <StatusTag value={row.status} />,
									},
									{
										title: t("common.submitted"),
										dataIndex: "submittedAt",
										valueType: "dateTime",
									},
								]}
							/>
						),
					},
					{
						key: "storage",
						label: t("menu.storage"),
						children: (
							<NodeTelemetryPanel
								key={`storage-${nodeId}`}
								nodeId={nodeId}
								storage
							/>
						),
					},
					{
						key: "diagnostics",
						label: t("menu.diagnostics"),
						children: (
							<NodeTelemetryPanel
								key={`diagnostics-${nodeId}`}
								nodeId={nodeId}
							/>
						),
					},
				]}
			/>
		</PageContainer>
	);
}

import {
	PageContainer,
	ProCard,
	ProDescriptions,
	ProTable,
} from "@ant-design/pro-components";
import { history, useIntl, useParams } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Space, Tabs } from "antd";
import ApiState, { ApiGap } from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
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
	return (
		<PageContainer
			title={t("nodes.detail")}
			subTitle={nodeId}
			extra={[
				<Button
					key="drain"
					danger
					disabled={query.data?.operationalState === "DRAINING"}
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
			<ApiState
				loading={query.isLoading}
				error={query.error}
				retry={() => query.refetch()}
			>
				<Tabs
					items={[
						{
							key: "overview",
							label: t("menu.overview"),
							children: (
								<ProCard>
									<ProDescriptions
										column={2}
										dataSource={query.data}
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
												dataIndex: "hostedGroups",
												render: (_, row) => row.hostedGroups?.length ?? 0,
											},
										]}
									/>
								</ProCard>
							),
						},
						{
							key: "groups",
							label: t("nodes.hosted"),
							children: (
								<ProCard>
									<Space direction="vertical" size="middle">
										{(query.data?.hostedGroups?.length || 0) > 100 && (
											<Alert
												type="info"
												message={intl.formatMessage(
													{ id: "nodes.hostedLimit" },
													{ total: query.data?.hostedGroups?.length || 0 },
												)}
											/>
										)}
										<Space wrap>
											{query.data?.hostedGroups?.slice(0, 100).map((id) => (
												<Button
													key={id}
													type="link"
													onClick={() =>
														history.push(`/groups/${encodeURIComponent(id)}`)
													}
												>
													{id}
												</Button>
											))}
										</Space>
									</Space>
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
							children: <ApiGap />,
						},
						{
							key: "diagnostics",
							label: t("menu.diagnostics"),
							children: <ApiGap />,
						},
					]}
				/>
			</ApiState>
		</PageContainer>
	);
}

import {
	PageContainer,
	ProCard,
	ProDescriptions,
} from "@ant-design/pro-components";
import { useIntl, useParams } from "@umijs/max";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Alert, Button, Space, Timeline } from "antd";
import { useEffect } from "react";
import ApiState from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import LeadershipOperationPanel from "@/components/LeadershipOperationPanel";
import RebalanceOperationPanel from "@/components/RebalanceOperationPanel";
import { rebalancePlans } from "@/services/rebalance";
import { admin } from "@/services/admin";

const terminal = new Set(["SUCCEEDED", "FAILED", "CANCELLED", "INDETERMINATE"]);

export default function OperationDetail() {
	const { operationId = "" } = useParams<{ operationId: string }>();
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const confirm = useConfirmMutation();
	const query = useQuery({
		queryKey: ["operation", operationId],
		queryFn: () => admin.operation(operationId),
		enabled: !!operationId,
		refetchInterval: (result) =>
			terminal.has(result.state.data?.status || "") &&
			!result.state.data?.attemptActive
				? false
				: 3_000,
	});
	const operation = query.data;
	const queryClient = useQueryClient();
	const history = useQuery({
		queryKey: ["operation-history", operationId, operation?.status],
		queryFn: () => admin.operationHistory(operationId),
		enabled: !!operationId && !!operation && !operation.rebalance,
		refetchInterval: terminal.has(operation?.status || "") ? false : 3_000,
	});
	useEffect(() => {
		if (terminal.has(operation?.status || "")) {
			queryClient.invalidateQueries({ queryKey: ["inventory-summary"] });
			queryClient.invalidateQueries({ queryKey: ["node"] });
			queryClient.invalidateQueries({ queryKey: ["node-summary"] });
			queryClient.invalidateQueries({ queryKey: ["group"] });
		}
	}, [operation?.status, queryClient]);
	return (
		<PageContainer
			title={t("operations.detail")}
			subTitle={operationId}
			extra={[
				<Button
					key="cancel"
					disabled={!operation || terminal.has(operation.status || "")}
					onClick={() => {
						const key = crypto.randomUUID();
						confirm(t("operations.cancel"), t("operations.cancelNotice"), () =>
							operation?.rebalance
								? rebalancePlans.cancel(
										operationId,
										operation.rebalance.operationRevision,
										key,
									)
								: admin.cancel(operationId),
						);
					}}
				>
					{t("operations.cancel")}
				</Button>,
			]}
		>
			<ApiState
				loading={query.isLoading}
				error={query.error}
				retry={() => query.refetch()}
			>
				{operation && (
					<Space direction="vertical" size="large" style={{ width: "100%" }}>
						{operation.status === "INDETERMINATE" && (
							<Alert
								type="warning"
								showIcon
								message={t("operations.indeterminate")}
							/>
						)}
						<ProCard>
							<ProDescriptions
								column={{ xs: 1, sm: 1, md: 2 }}
								dataSource={operation}
								columns={[
									{
										title: t("common.operation"),
										dataIndex: "operationId",
										render: (_, row) => <ResourceId value={row.operationId} />,
									},
									{
										title: t("common.type"),
										dataIndex: "type",
										render: (_, row) =>
											row.type ? t(`type.${row.type}`) : "—",
									},
									{
										title: t("common.status"),
										dataIndex: "status",
										render: (_, row) => <StatusTag value={row.status} />,
									},
									{
										title: t("common.resource"),
										dataIndex: "resource",
										render: (_, row) => (
											<ResourceId
												value={
													row.resource?.groupId ||
													row.resource?.nodeId ||
													row.resource?.clusterId
												}
											/>
										),
									},
									{
										title: t("common.submitted"),
										dataIndex: "submittedAt",
										valueType: "dateTime",
									},
									{
										title: t("common.updated"),
										dataIndex: "updatedAt",
										valueType: "dateTime",
									},
									{
										title: t("common.progress"),
										dataIndex: "groupsCompleted",
										render: (_, row) =>
											row.groupsTotal
												? `${row.groupsCompleted ?? 0} / ${row.groupsTotal}`
												: "—",
									},
									{ title: t("common.result"), dataIndex: "result" },
									{ title: t("operations.failure"), dataIndex: "failureCode" },
								]}
							/>
						</ProCard>
						{operation.type === "LEADERSHIP_TRANSFER" && (
							<LeadershipOperationPanel operationId={operationId} />
						)}
						{operation.rebalance && (
							<RebalanceOperationPanel
								operation={operation}
								refresh={() => query.refetch()}
							/>
						)}
						{!operation.rebalance && (
							<ProCard title={t("operations.timeline")}>
								<ApiState
									loading={history.isLoading}
									error={history.error}
									retry={() => history.refetch()}
								>
									<Space
										direction="vertical"
										size="middle"
										style={{ width: "100%" }}
									>
										{history.data?.recovered && (
											<Alert
												type="warning"
												message={t("operations.recovered")}
											/>
										)}
										{!!history.data?.discardedEvents && (
											<Alert
												type="warning"
												message={intl.formatMessage(
													{ id: "operations.truncated" },
													{ count: history.data.discardedEvents },
												)}
											/>
										)}
										{["REBALANCE", "NODE_DRAIN"].includes(
											operation.type || "",
										) && (
											<Alert type="info" message={t("operations.phaseNote")} />
										)}
										<Timeline
											items={(history.data?.events || []).map((event) => ({
												key: event.sequence,
												children: (
													<Space direction="vertical" size="small">
														<span>
															{event.at} · {t(`event.${event.kind}`)}
														</span>
														<Space wrap>
															<StatusTag value={event.status} />
															{event.groupId && (
																<ResourceId value={event.groupId} />
															)}
															{event.phase && <StatusTag value={event.phase} />}
															{event.failureCode}
														</Space>
														{event.kind === "PROGRESS" && (
															<span>
																{t("common.progress")}: {event.groupsCompleted}{" "}
																/ {event.groupsTotal} ·{" "}
																{t("operations.blocked")}: {event.groupsBlocked}
															</span>
														)}
													</Space>
												),
											}))}
										/>
									</Space>
								</ApiState>
							</ProCard>
						)}
					</Space>
				)}
			</ApiState>
		</PageContainer>
	);
}

import {
	PageContainer,
	ProCard,
	ProDescriptions,
} from "@ant-design/pro-components";
import { useIntl, useParams } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Space, Timeline } from "antd";
import ApiState from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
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
			terminal.has(result.state.data?.status || "") ? false : 3_000,
	});
	const operation = query.data;
	return (
		<PageContainer
			title={t("operations.detail")}
			subTitle={operationId}
			extra={[
				<Button
					key="cancel"
					disabled={!operation || terminal.has(operation.status || "")}
					onClick={() =>
						confirm(t("operations.cancel"), t("operations.cancelNotice"), () =>
							admin.cancel(operationId),
						)
					}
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
								column={2}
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
											`${row.groupsCompleted ?? 0} / ${row.groupsTotal ?? 0}`,
									},
									{ title: t("common.result"), dataIndex: "result" },
									{ title: t("common.error"), dataIndex: "failureCode" },
								]}
							/>
						</ProCard>
						<ProCard title={t("common.progress")}>
							<Timeline
								items={[
									{
										children: `${t("common.submitted")}: ${operation.submittedAt || "—"}`,
									},
									{
										children: `${t("common.updated")}: ${operation.updatedAt || "—"} · ${operation.status || "—"}`,
									},
								]}
							/>
						</ProCard>
					</Space>
				)}
			</ApiState>
		</PageContainer>
	);
}

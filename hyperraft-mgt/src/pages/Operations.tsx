import { PageContainer, ProTable } from "@ant-design/pro-components";
import { history, useIntl } from "@umijs/max";
import { Button, Progress } from "antd";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

const statuses = [
	"PENDING",
	"RUNNING",
	"SUCCEEDED",
	"FAILED",
	"INDETERMINATE",
	"CANCEL_REQUESTED",
	"CANCELLED",
];
const types = [
	"NODE_DRAIN",
	"GROUP_CREATE",
	"MEMBERSHIP_CHANGE",
	"LEADERSHIP_TRANSFER",
	"SNAPSHOT_CAPTURE",
	"REBALANCE",
];

export default function Operations() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	return (
		<PageContainer title={t("operations.title")}>
			<ProTable<
				API.Operation,
				{ status?: string; type?: string; groupId?: string; nodeId?: string }
			>
				scroll={{ x: 1250 }}
				rowKey="operationId"
				options={{ reload: true, density: true, setting: true }}
				pagination={{
					defaultPageSize: 20,
					pageSizeOptions: [20, 50, 100],
					showSizeChanger: true,
					showTotal: (total) => `${t("common.total")}: ${total}`,
				}}
				request={async (params) => {
					const page = await admin.operations(params.current, params.pageSize, {
						status: params.status || undefined,
						type: params.type || undefined,
						groupId: params.groupId || undefined,
						nodeId: params.nodeId || undefined,
					});
					return { data: page.items, total: page.total, success: true };
				}}
				columns={[
					{
						title: t("common.operation"),
						dataIndex: "operationId",
						search: false,
						ellipsis: true,
						render: (_, row) => <ResourceId value={row.operationId} />,
					},
					{
						title: t("common.type"),
						dataIndex: "type",
						valueType: "select",
						valueEnum: Object.fromEntries(
							types.map((value) => [value, { text: t(`type.${value}`) }]),
						),
					},
					{
						title: t("common.status"),
						dataIndex: "status",
						valueType: "select",
						valueEnum: Object.fromEntries(
							statuses.map((value) => [
								value,
								{
									text: intl.formatMessage({
										id: `status.${value}`,
										defaultMessage: value,
									}),
								},
							]),
						),
						render: (_, row) => <StatusTag value={row.status} />,
					},
					{ title: t("common.group"), dataIndex: "groupId", hideInTable: true },
					{ title: t("common.node"), dataIndex: "nodeId", hideInTable: true },
					{
						title: t("common.resource"),
						dataIndex: "resource",
						search: false,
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
						title: t("common.progress"),
						dataIndex: "groupsCompleted",
						search: false,
						render: (_, row) =>
							row.groupsTotal ? (
								<Progress
									size="small"
									percent={Math.round(
										(100 * Number(row.groupsCompleted || 0)) /
											Number(row.groupsTotal),
									)}
								/>
							) : (
								"—"
							),
					},
					{
						title: t("common.submitted"),
						dataIndex: "submittedAt",
						valueType: "dateTime",
						search: false,
					},
					{
						title: t("common.actions"),
						valueType: "option",
						render: (_, row) => (
							<Button
								type="link"
								onClick={() => history.push(`/operations/${row.operationId}`)}
							>
								{t("common.view")}
							</Button>
						),
					},
				]}
			/>
		</PageContainer>
	);
}

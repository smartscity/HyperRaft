import { PageContainer, ProTable } from "@ant-design/pro-components";
import { history, useIntl } from "@umijs/max";
import { Button } from "antd";
import ResourceId from "@/components/ResourceId";
import { admin } from "@/services/admin";

type Row = { nodeId: string };

export default function Nodes() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	return (
		<PageContainer title={t("nodes.title")}>
			<ProTable<Row>
				rowKey="nodeId"
				search={false}
				options={{ reload: true, density: true, setting: true }}
				pagination={{
					defaultPageSize: 20,
					pageSizeOptions: [20, 50, 100],
					showSizeChanger: true,
					showTotal: (total) => `${t("common.total")}: ${total}`,
				}}
				request={async (params) => {
					const page = await admin.nodes(params.current, params.pageSize);
					return {
						data: page.items.map((nodeId) => ({ nodeId })),
						total: page.total,
						success: true,
					};
				}}
				columns={[
					{
						title: t("common.nodeId"),
						dataIndex: "nodeId",
						render: (_, row) => <ResourceId value={row.nodeId} />,
					},
					{
						title: t("common.actions"),
						valueType: "option",
						render: (_, row) => (
							<Button
								type="link"
								onClick={() =>
									history.push(`/nodes/${encodeURIComponent(row.nodeId)}`)
								}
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

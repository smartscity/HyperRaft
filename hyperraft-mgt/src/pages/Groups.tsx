import { PageContainer, ProTable } from "@ant-design/pro-components";
import { history, useIntl } from "@umijs/max";
import { Button } from "antd";
import ResourceId from "@/components/ResourceId";
import { admin } from "@/services/admin";

type Row = { groupId: string };

export default function Groups() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	return (
		<PageContainer title={t("groups.title")}>
			<ProTable<Row>
				rowKey="groupId"
				search={false}
				options={{ reload: true, density: true, setting: true }}
				pagination={{
					defaultPageSize: 20,
					pageSizeOptions: [20, 50, 100],
					showSizeChanger: true,
					showTotal: (total) => `${t("common.total")}: ${total}`,
				}}
				request={async (params) => {
					const page = await admin.groups(params.current, params.pageSize);
					return {
						data: page.items.map((groupId) => ({ groupId })),
						total: page.total,
						success: true,
					};
				}}
				columns={[
					{
						title: t("common.groupId"),
						dataIndex: "groupId",
						render: (_, row) => <ResourceId value={row.groupId} />,
					},
					{
						title: t("common.actions"),
						valueType: "option",
						render: (_, row) => (
							<Button
								type="link"
								onClick={() =>
									history.push(`/groups/${encodeURIComponent(row.groupId)}`)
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

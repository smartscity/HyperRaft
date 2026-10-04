import {
	PageContainer,
	ProDescriptions,
	ProTable,
} from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Button, Drawer, Space } from "antd";
import { useState } from "react";
import ApiState from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
import ResourceId from "@/components/ResourceId";
import { admin } from "@/services/admin";

function SnapshotReview({ groupId }: { groupId: string }) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const confirm = useConfirmMutation();
	const query = useQuery({
		queryKey: ["snapshot", groupId],
		queryFn: () => admin.snapshot(groupId),
	});
	return (
		<ApiState
			loading={query.isLoading}
			error={query.error}
			retry={() => query.refetch()}
		>
			<Space direction="vertical" size="large" style={{ width: "100%" }}>
				<ProDescriptions
					column={1}
					dataSource={query.data}
					columns={[
						{
							title: t("common.group"),
							render: () => <ResourceId value={groupId} />,
						},
						{
							title: t("common.status"),
							dataIndex: "present",
							render: (_, row) =>
								row.present ? t("common.actual") : t("snapshots.absent"),
						},
						{ title: t("snapshots.index"), dataIndex: "lastIncludedIndex" },
						{ title: t("snapshots.term"), dataIndex: "lastIncludedTerm" },
						{ title: t("snapshots.bytes"), dataIndex: "payloadBytes" },
					]}
				/>
				<Button
					type="primary"
					onClick={() =>
						confirm(
							intl.formatMessage({ id: "snapshots.confirm" }, { groupId }),
							t("snapshots.impact"),
							() => admin.triggerSnapshot(groupId),
						)
					}
				>
					{t("snapshots.trigger")}
				</Button>
			</Space>
		</ApiState>
	);
}

export default function Snapshots() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [selected, setSelected] = useState<string>();
	return (
		<PageContainer title={t("snapshots.title")}>
			<ProTable<{ groupId: string }>
				rowKey="groupId"
				search={false}
				options={{ reload: true, density: true, setting: true }}
				pagination={{
					defaultPageSize: 20,
					pageSizeOptions: [20, 50, 100],
					showSizeChanger: true,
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
						title: t("common.group"),
						dataIndex: "groupId",
						render: (_, row) => <ResourceId value={row.groupId} />,
					},
					{
						title: t("common.actions"),
						valueType: "option",
						render: (_, row) => (
							<Button type="link" onClick={() => setSelected(row.groupId)}>
								{t("common.view")}
							</Button>
						),
					},
				]}
			/>
			<Drawer
				title={selected}
				open={!!selected}
				onClose={() => setSelected(undefined)}
				width={600}
			>
				{selected && <SnapshotReview groupId={selected} />}
			</Drawer>
		</PageContainer>
	);
}

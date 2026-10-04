import {
	PageContainer,
	ProCard,
	ProDescriptions,
	ProTable,
} from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Alert, Button, Drawer, Space } from "antd";
import { useState } from "react";
import ApiState from "@/components/ApiState";
import { useConfirmMutation } from "@/components/Mutation";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

function RebalanceReview({ groupId }: { groupId: string }) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const confirm = useConfirmMutation();
	const current = useQuery({
		queryKey: ["rebalance", groupId],
		queryFn: async () => {
			try {
				return await admin.rebalance(groupId);
			} catch (error) {
				if (
					(error as { response?: { status?: number } }).response?.status === 404
				) {
					return null;
				}
				throw error;
			}
		},
	});
	const preview = useQuery({
		queryKey: ["placement", groupId],
		queryFn: () => admin.placement(1, 1, groupId),
	});
	const actual = useQuery({
		queryKey: ["group", groupId],
		queryFn: () => admin.group(groupId),
	});
	const target = preview.data?.targets?.[0];
	return (
		<ApiState
			loading={current.isLoading || preview.isLoading || actual.isLoading}
			error={current.error || preview.error || actual.error}
			retry={() => {
				current.refetch();
				preview.refetch();
				actual.refetch();
			}}
		>
			<Space direction="vertical" size="large" style={{ width: "100%" }}>
				<Alert type="info" showIcon message={t("rebalance.preview")} />
				{current.data === null && (
					<Alert type="info" showIcon message={t("rebalance.notStarted")} />
				)}
				{current.data && (
					<ProDescriptions
						column={1}
						dataSource={current.data ?? undefined}
						columns={[
							{
								title: t("common.phase"),
								dataIndex: "phase",
								render: (_, row) => <StatusTag value={row.phase} />,
							},
							{ title: t("common.leader"), dataIndex: ["actual", "leader"] },
							{
								title: t("common.commitIndex"),
								dataIndex: ["actual", "commitIndex"],
							},
							{ title: t("common.error"), dataIndex: "lastError" },
						]}
					/>
				)}
				<ProCard split="vertical">
					<ProCard title={t("common.actual")}>
						<ProDescriptions
							column={1}
							dataSource={actual.data}
							columns={[
								{
									title: t("common.voters"),
									dataIndex: "voters",
									render: (_, row) => row.voters?.join(", ") || "—",
								},
								{
									title: t("common.learners"),
									dataIndex: "learners",
									render: (_, row) => row.learners?.join(", ") || "—",
								},
								{
									title: t("common.replicas"),
									dataIndex: "hostedNodes",
									render: (_, row) => row.hostedNodes?.join(", ") || "—",
								},
							]}
						/>
					</ProCard>
					<ProCard title={t("common.desired")}>
						<ProDescriptions
							column={1}
							dataSource={target}
							columns={[
								{
									title: t("common.voters"),
									dataIndex: "voters",
									render: (_, row) => row.voters?.join(", ") || "—",
								},
								{
									title: t("common.learners"),
									dataIndex: "learners",
									render: (_, row) => row.learners?.join(", ") || "—",
								},
							]}
						/>
					</ProCard>
				</ProCard>
				<Button
					type="primary"
					danger
					disabled={!target}
					onClick={() =>
						confirm(
							intl.formatMessage({ id: "rebalance.confirm" }, { groupId }),
							t("rebalance.impact"),
							() => admin.executeRebalance(groupId),
						)
					}
				>
					{t("rebalance.execute")}
				</Button>
			</Space>
		</ApiState>
	);
}

export default function Rebalance() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [selected, setSelected] = useState<string>();
	return (
		<PageContainer title={t("rebalance.title")}>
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
				width={720}
			>
				{selected && <RebalanceReview groupId={selected} />}
			</Drawer>
		</PageContainer>
	);
}

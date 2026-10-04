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
import ResourceId from "@/components/ResourceId";
import { admin } from "@/services/admin";

function Compare({ target }: { target: API.PlacementTarget }) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const query = useQuery({
		queryKey: ["group", target.groupId],
		queryFn: () => admin.group(target.groupId || ""),
		enabled: !!target.groupId,
	});
	return (
		<ApiState
			loading={query.isLoading}
			error={query.error}
			retry={() => query.refetch()}
		>
			<ProCard split="vertical">
				<ProCard title={t("common.actual")}>
					<ProDescriptions
						column={1}
						dataSource={query.data}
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
		</ApiState>
	);
}

export default function Placement() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [summary, setSummary] = useState<API.Placement>();
	const [selected, setSelected] = useState<API.PlacementTarget>();
	return (
		<PageContainer title={t("placement.title")}>
			<Space direction="vertical" size="large" style={{ width: "100%" }}>
				<Alert type="info" showIcon message={t("placement.note")} />
				{summary && (
					<ProCard>
						<ProDescriptions
							column={3}
							dataSource={summary}
							columns={[
								{ title: t("placement.eligible"), dataIndex: "eligibleNodes" },
								{ title: t("overview.groups"), dataIndex: "groupCount" },
								{
									title: t("placement.degraded"),
									dataIndex: "voterDomainDegradedGroups",
								},
							]}
						/>
					</ProCard>
				)}
				<ProTable<API.PlacementTarget>
					scroll={{ x: 850 }}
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
						const result = await admin.placement(
							params.current,
							params.pageSize,
						);
						setSummary(result);
						return {
							data: result.targets || [],
							total: result.total || 0,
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
							title: `${t("common.desired")} · ${t("common.voters")}`,
							dataIndex: "voters",
							render: (_, row) => row.voters?.join(", ") || "—",
						},
						{
							title: `${t("common.desired")} · ${t("common.learners")}`,
							dataIndex: "learners",
							render: (_, row) => row.learners?.join(", ") || "—",
						},
						{
							title: t("common.actions"),
							valueType: "option",
							render: (_, row) => (
								<Button type="link" onClick={() => setSelected(row)}>
									{t("common.view")}
								</Button>
							),
						},
					]}
				/>
				<Drawer
					title={selected?.groupId}
					open={!!selected}
					onClose={() => setSelected(undefined)}
					width={720}
				>
					{selected && <Compare target={selected} />}
				</Drawer>
			</Space>
		</PageContainer>
	);
}

import { useIntl } from "@umijs/max";
import {
	ProCard,
	ProTable,
	StatisticCard,
	PageContainer,
} from "@ant-design/pro-components";
import { useQuery } from "@tanstack/react-query";
import { Space } from "antd";
import InventoryCoverage from "@/components/InventoryCoverage";
import ApiState from "@/components/ApiState";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

export default function Overview() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const cluster = useQuery({
		queryKey: ["inventory-summary"],
		queryFn: admin.summary,
		refetchInterval: 5_000,
	});
	const running = useQuery({
		queryKey: ["running-count"],
		queryFn: () => admin.operations(1, 1, { status: "RUNNING" }),
		refetchInterval: 5_000,
	});
	return (
		<PageContainer
			title={t("overview.title")}
			subTitle={t("overview.subtitle")}
		>
			<ApiState
				loading={cluster.isLoading}
				error={cluster.error}
				retry={() => cluster.refetch()}
			>
				<Space direction="vertical" size="large" style={{ width: "100%" }}>
					<div className="mgt-stat-grid">
						<StatisticCard
							statistic={{
								title: t("overview.nodes"),
								value: cluster.data?.nodeCount ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("overview.groups"),
								value: cluster.data?.groupCount ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("common.ongoing"),
								value: running.data?.total ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("overview.leaders"),
								value: cluster.data?.leaderCount ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("overview.voters"),
								value: cluster.data?.voterCount ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("overview.learners"),
								value: cluster.data?.learnerCount ?? "—",
							}}
						/>
						<StatisticCard
							statistic={{
								title: t("overview.unhealthy"),
								value: cluster.data?.unhealthyGroups ?? "—",
							}}
						/>
					</div>
					<InventoryCoverage data={cluster.data} />
					<ProCard title={t("overview.recent")}>
						<ProTable<API.Operation>
							scroll={{ x: 680 }}
							rowKey="operationId"
							search={false}
							options={{ reload: true, density: true, setting: true }}
							pagination={{
								defaultPageSize: 20,
								pageSizeOptions: [20, 50, 100],
								showSizeChanger: true,
								showTotal: (total) => `${t("common.total")}: ${total}`,
							}}
							request={async (params) => {
								const page = await admin.operations(
									params.current,
									params.pageSize,
								);
								return { data: page.items, total: page.total, success: true };
							}}
							columns={[
								{
									title: t("common.operation"),
									dataIndex: "operationId",
									ellipsis: true,
									render: (_, row) => (
										<a href={`/operations/${row.operationId}`}>
											{row.operationId}
										</a>
									),
								},
								{
									title: t("common.type"),
									dataIndex: "type",
									render: (_, row) => (row.type ? t(`type.${row.type}`) : "—"),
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
					</ProCard>
				</Space>
			</ApiState>
		</PageContainer>
	);
}

import {
	PageContainer,
	ProCard,
	ProDescriptions,
} from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import ApiState from "@/components/ApiState";
import InventoryCoverage from "@/components/InventoryCoverage";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

export default function Cluster() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const query = useQuery({
		queryKey: ["inventory-summary"],
		queryFn: admin.summary,
		refetchInterval: 10_000,
	});
	return (
		<PageContainer title={t("cluster.title")}>
			<ApiState
				loading={query.isLoading}
				error={query.error}
				retry={() => query.refetch()}
			>
				<ProCard>
					<ProDescriptions
						column={2}
						dataSource={query.data}
						columns={[
							{
								title: t("cluster.id"),
								dataIndex: "clusterId",
								render: (_, row) => <ResourceId value={row.clusterId} />,
							},
							{ title: t("overview.nodes"), dataIndex: "nodeCount" },
							{ title: t("overview.groups"), dataIndex: "groupCount" },
							{
								title: t("common.health"),
								dataIndex: "health",
								render: (_, row) => <StatusTag value={row.health} />,
							},
							{ title: t("overview.leaders"), dataIndex: "leaderCount" },
							{ title: t("overview.voters"), dataIndex: "voterCount" },
							{ title: t("overview.learners"), dataIndex: "learnerCount" },
							{ title: t("inventory.unknown"), dataIndex: "unknownGroups" },
						]}
					/>
					<InventoryCoverage data={query.data} />
				</ProCard>
			</ApiState>
		</PageContainer>
	);
}

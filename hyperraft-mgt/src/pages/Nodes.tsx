import { PageContainer, ProTable } from "@ant-design/pro-components";
import { useIntl, history } from "@umijs/max";
import { Alert, Button, Space } from "antd";
import { useState } from "react";
import InventoryCoverage from "@/components/InventoryCoverage";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";
import { inventoryParams } from "@/services/pagination";

export default function Nodes() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [failed, setFailed] = useState(false);
	const [coverage, setCoverage] = useState<API.NodeSummaryPage>();
	return (
		<PageContainer title={t("nodes.title")}>
			<Space direction="vertical" size="middle" style={{ width: "100%" }}>
				{failed ? (
					<Alert type="error" showIcon message={t("inventory.unavailable")} />
				) : (
					<InventoryCoverage data={coverage} />
				)}
				<ProTable<API.NodeSummary>
					dataSource={failed ? [] : undefined}
					onRequestError={() => setFailed(true)}
					rowKey="nodeId"
					scroll={{ x: 1100 }}
					polling={5_000}
					search={{ labelWidth: "auto" }}
					options={{ reload: true, density: true, setting: true }}
					pagination={{
						defaultPageSize: 20,
						pageSizeOptions: [20, 50, 100],
						showSizeChanger: true,
					}}
					request={async (params, sort) => {
						const page = await admin.nodeSummaries(
							inventoryParams(
								{
									current: params.current,
									pageSize: params.pageSize,
									search: params.search,
									health: params.health,
									state: params.state,
								},
								sort,
							),
						);
						setFailed(false);
						setCoverage(page);
						return { data: page.items, total: page.total, success: true };
					}}
					columns={[
						{
							title: t("common.nodeId"),
							dataIndex: "search",
							hideInTable: true,
						},
						{
							title: t("common.nodeId"),
							dataIndex: "nodeId",
							search: false,
							sorter: true,
							render: (_, row) => <ResourceId value={row.nodeId} />,
						},
						{
							title: t("common.health"),
							dataIndex: "health",
							valueType: "select",
							valueEnum: Object.fromEntries(
								["HEALTHY", "DEGRADED", "UNHEALTHY", "UNKNOWN"].map((value) => [
									value,
									t(`status.${value}`),
								]),
							),
							render: (_, row) => <StatusTag value={row.health} />,
						},
						{
							title: t("nodes.operational"),
							key: "state",
							dataIndex: "operationalState",
							valueType: "select",
							valueEnum: Object.fromEntries(
								["ACTIVE", "DRAINING", "UNAVAILABLE"].map((value) => [
									value,
									t(`status.${value}`),
								]),
							),
							render: (_, row) => <StatusTag value={row.operationalState} />,
						},
						{
							title: t("nodes.hosted"),
							dataIndex: "groupCount",
							sorter: true,
							search: false,
						},
						{
							title: t("nodes.leaderCount"),
							dataIndex: "leaderCount",
							sorter: true,
							search: false,
						},
						{
							title: t("overview.voters"),
							dataIndex: "voterCount",
							sorter: true,
							search: false,
						},
						{
							title: t("overview.learners"),
							dataIndex: "learnerCount",
							sorter: true,
							search: false,
						},
						{
							title: t("common.actions"),
							valueType: "option",
							render: (_, row) => (
								<Button
									type="link"
									onClick={() =>
										history.push(
											`/nodes/${encodeURIComponent(row.nodeId || "")}`,
										)
									}
								>
									{t("common.view")}
								</Button>
							),
						},
					]}
				/>
			</Space>
		</PageContainer>
	);
}

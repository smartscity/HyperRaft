import { PageContainer, ProTable } from "@ant-design/pro-components";
import { useIntl, history } from "@umijs/max";
import { Alert, Button, Space } from "antd";
import { useState } from "react";
import InventoryCoverage from "@/components/InventoryCoverage";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";
import { inventoryParams } from "@/services/pagination";

export default function Groups() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [failed, setFailed] = useState(false);
	const [coverage, setCoverage] = useState<API.GroupSummaryPage>();
	return (
		<PageContainer title={t("groups.title")}>
			<Space direction="vertical" size="middle" style={{ width: "100%" }}>
				{failed ? (
					<Alert type="error" showIcon message={t("inventory.unavailable")} />
				) : (
					<InventoryCoverage data={coverage} />
				)}
				<ProTable<API.GroupSummary>
					dataSource={failed ? [] : undefined}
					onRequestError={() => setFailed(true)}
					rowKey="groupId"
					scroll={{ x: 1600 }}
					polling={5_000}
					search={{ labelWidth: "auto" }}
					options={{ reload: true, density: true, setting: true }}
					pagination={{
						defaultPageSize: 20,
						pageSizeOptions: [20, 50, 100],
						showSizeChanger: true,
					}}
					request={async (params, sort) => {
						const page = await admin.groupSummaries(
							inventoryParams(
								{
									current: params.current,
									pageSize: params.pageSize,
									search: params.search,
									health: params.health,
									membership: params.membership,
									leader: params.leader,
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
							title: t("common.groupId"),
							dataIndex: "search",
							hideInTable: true,
						},
						{
							title: t("common.groupId"),
							dataIndex: "groupId",
							search: false,
							sorter: true,
							render: (_, row) => <ResourceId value={row.groupId} />,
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
							title: t("common.leader"),
							dataIndex: "leader",
							render: (_, row) => <ResourceId value={row.leader} />,
						},
						{
							title: t("common.membership"),
							key: "membership",
							dataIndex: "membershipKind",
							valueType: "select",
							valueEnum: Object.fromEntries(
								["STABLE", "JOINT", "UNKNOWN"].map((value) => [
									value,
									t(`status.${value}`),
								]),
							),
							render: (_, row) => <StatusTag value={row.membershipKind} />,
						},
						{
							title: t("common.term"),
							dataIndex: "term",
							sorter: true,
							search: false,
						},
						{
							title: t("common.commitIndex"),
							dataIndex: "commitIndex",
							sorter: true,
							search: false,
						},
						{
							title: t("inventory.observed"),
							dataIndex: "observedAt",
							valueType: "dateTime",
							search: false,
						},
						{
							title: t("inventory.freshness"),
							dataIndex: "stale",
							search: false,
							render: (_, row) => (
								<StatusTag value={row.stale ? "STALE" : "FRESH"} />
							),
						},
						{
							title: t("inventory.committed"),
							dataIndex: "membershipCommitted",
							search: false,
							render: (_, row) =>
								t(row.membershipCommitted ? "common.yes" : "common.no"),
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
											`/groups/${encodeURIComponent(row.groupId || "")}`,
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

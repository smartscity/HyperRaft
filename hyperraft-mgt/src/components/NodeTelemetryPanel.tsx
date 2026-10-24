import { ProTable } from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { Alert, Select, Space, Tabs, Typography } from "antd";
import { useState } from "react";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

export default function NodeTelemetryPanel({
	nodeId,
	storage = false,
}: {
	nodeId: string;
	storage?: boolean;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [section, setSection] = useState<"groups" | "metrics">(
		storage ? "metrics" : "groups",
	);
	const [prefix, setPrefix] = useState(storage ? "storage" : "all");
	const [failed, setFailed] = useState(false);
	const [sample, setSample] = useState<API.TelemetryPage>();
	return (
		<Space direction="vertical" size="middle" style={{ width: "100%" }}>
			<Alert type="info" showIcon message={t("telemetry.note")} />
			{failed && (
				<Alert type="error" showIcon message={t("inventory.unavailable")} />
			)}
			{sample && !failed && (
				<Space wrap>
					<StatusTag value={sample.availability} />
					<StatusTag value={sample.health} />
					<Typography.Text type="secondary">
						{t("inventory.observed")}: {sample.collectedAt}
					</Typography.Text>
				</Space>
			)}
			{sample && !failed && sample.availability !== "AVAILABLE" && (
				<Alert
					type="warning"
					showIcon
					message={t(`telemetry.${sample.availability}`)}
				/>
			)}
			{sample?.metricsTruncated && section === "metrics" && (
				<Alert type="warning" showIcon message={t("telemetry.truncated")} />
			)}
			{!storage && (
				<Tabs
					activeKey={section}
					onChange={(value) => setSection(value as "groups" | "metrics")}
					items={[
						{ key: "groups", label: t("diagnostics.group") },
						{ key: "metrics", label: t("telemetry.metrics") },
					]}
				/>
			)}
			{section === "metrics" && (
				<Select
					aria-label={t("telemetry.family")}
					value={prefix}
					style={{ width: 220 }}
					onChange={setPrefix}
					options={[
						"all",
						"storage",
						"queue",
						"snapshot",
						"recovery",
						"client",
						"raft",
						"replication",
					].map((value) => ({ value, label: t(`telemetry.family.${value}`) }))}
				/>
			)}
			{section === "groups" ? (
				<ProTable<API.TelemetryGroup>
					key={`groups-${nodeId}`}
					dataSource={failed ? [] : undefined}
					onRequestError={() => setFailed(true)}
					rowKey="groupId"
					search={false}
					polling={10_000}
					scroll={{ x: 1100 }}
					pagination={{
						defaultPageSize: 20,
						pageSizeOptions: [20, 50, 100],
						showSizeChanger: true,
					}}
					request={async (params) => {
						const page = await admin.nodeTelemetry(
							nodeId,
							"groups",
							params.current,
							params.pageSize,
						);
						setFailed(false);
						setSample(page);
						return { data: page.groups, total: page.total, success: true };
					}}
					columns={[
						{
							title: t("common.groupId"),
							dataIndex: "groupId",
							render: (_, row) => (
								<a href={`/groups/${encodeURIComponent(row.groupId || "")}`}>
									<ResourceId value={row.groupId} />
								</a>
							),
						},
						{
							title: t("common.role"),
							dataIndex: "role",
							render: (_, row) => <StatusTag value={row.role} />,
						},
						{ title: t("common.leader"), dataIndex: "leaderId" },
						{ title: t("common.term"), dataIndex: "term" },
						{ title: t("common.commitIndex"), dataIndex: "commitIndex" },
						{ title: t("telemetry.lastLog"), dataIndex: "lastLogIndex" },
						{
							title: t("telemetry.running"),
							dataIndex: "running",
							render: (_, row) => t(row.running ? "common.yes" : "common.no"),
						},
						{
							title: t("telemetry.failed"),
							dataIndex: "failed",
							render: (_, row) => t(row.failed ? "common.yes" : "common.no"),
						},
					]}
				/>
			) : (
				<ProTable<API.TelemetryMetric>
					key={`metrics-${nodeId}-${prefix}`}
					dataSource={failed ? [] : undefined}
					onRequestError={() => setFailed(true)}
					rowKey={(row) => `${row.name}:${JSON.stringify(row.labels)}`}
					search={false}
					polling={10_000}
					scroll={{ x: 850 }}
					pagination={{
						defaultPageSize: 20,
						pageSizeOptions: [20, 50, 100],
						showSizeChanger: true,
					}}
					request={async (params) => {
						const page = await admin.nodeTelemetry(
							nodeId,
							"metrics",
							params.current,
							params.pageSize,
							prefix,
						);
						setFailed(false);
						setSample(page);
						return { data: page.metrics, total: page.total, success: true };
					}}
					columns={[
						{
							title: t("telemetry.name"),
							dataIndex: "name",
							width: 340,
							copyable: true,
						},
						{ title: t("telemetry.value"), dataIndex: "value" },
						{
							title: t("telemetry.labels"),
							dataIndex: "labels",
							render: (_, row) =>
								Object.entries(row.labels || {})
									.map(([key, value]) => `${key}=${String(value)}`)
									.join(" · "),
						},
					]}
				/>
			)}
		</Space>
	);
}

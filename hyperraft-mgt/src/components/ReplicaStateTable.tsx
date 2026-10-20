import { ProTable } from "@ant-design/pro-components";
import { useQuery } from "@tanstack/react-query";
import { useIntl } from "@umijs/max";
import { Alert, Descriptions, Space, Tooltip, Typography } from "antd";
import ApiState from "@/components/ApiState";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

/**
 * Presents role and catch-up evidence independently, retaining decimal indices.
 */
export default function ReplicaStateTable({ groupId }: { groupId: string }) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const query = useQuery({
		queryKey: ["replica-state", groupId],
		queryFn: () => admin.replicaState(groupId),
		refetchInterval: 5_000,
		retry: false,
	});
	const unknown = t("common.unknown");
	const reason = (value?: string) =>
		intl.formatMessage({
			id: `replica.reason.${value || "UNKNOWN"}`,
			defaultMessage: value || unknown,
		});
	return (
		<ApiState
			loading={query.isLoading}
			error={query.error}
			retry={() => query.refetch()}
		>
			{query.data?.coverage?.expected == null && (
				<Alert type="info" showIcon message={t("replica.membershipUnknown")} />
			)}
			<ProTable<API.ReplicaState>
				rowKey="nodeId"
				search={false}
				options={false}
				pagination={{ pageSize: 20 }}
				scroll={{ x: 900 }}
				dataSource={query.data?.replicas}
				columns={[
					{
						title: t("common.node"),
						dataIndex: "nodeId",
						render: (_, row) => <ResourceId value={row.nodeId} />,
					},
					{
						title: t("common.role"),
						dataIndex: "role",
						render: (_, row) => (
							<Tooltip
								title={
									row.role === "LEARNER"
										? t("replica.learnerHint")
										: reason(row.reason)
								}
							>
								<span>
									<StatusTag value={row.role} />
								</span>
							</Tooltip>
						),
					},
					{
						title: t("replica.sync"),
						render: (_, row) => (
							<Space direction="vertical" size={0}>
								{row.catchUp?.reason === "NOT_APPLICABLE" ? (
									"—"
								) : (
									<StatusTag value={row.catchUp?.phase} />
								)}
								<Typography.Text type="secondary">
									{reason(row.catchUp?.reason)}
								</Typography.Text>
							</Space>
						),
					},
					{
						title: t("common.progress"),
						render: (_, row) => (
							<Space direction="vertical" size={0} className="mgt-mono">
								<span>
									{row.catchUp?.reason === "NOT_APPLICABLE"
										? "—"
										: intl.formatMessage(
												{ id: "replica.matched" },
												{
													match: row.catchUp?.matchIndex ?? unknown,
													target:
														row.catchUp?.barrierIndex ??
														(row.catchUp?.reason === "NO_ACTIVE_TARGET"
															? t("replica.noTarget")
															: unknown),
												},
											)}
								</span>
								<span>
									{intl.formatMessage(
										{ id: "replica.applied" },
										{
											applied: row.catchUp?.appliedIndex ?? unknown,
										},
									)}
								</span>
							</Space>
						),
					},
					{
						title: t("replica.sample"),
						render: (_, row) => (
							<Space direction="vertical" size={0}>
								<span>{row.observedAt ?? unknown}</span>
								<span>
									{row.sourceAgeMillis == null
										? unknown
										: `${row.sourceAgeMillis} ms`}
								</span>
								{row.availability !== "AVAILABLE" && (
									<span>{reason(row.reason)}</span>
								)}
								{row.catchUp?.observedAt &&
									row.catchUp.observedAt !== row.observedAt && (
										<Typography.Text type="secondary">
											{t("replica.progressSample")}: {row.catchUp.observedAt}
										</Typography.Text>
									)}
							</Space>
						),
					},
				]}
				expandable={{
					expandedRowRender: (row) => (
						<Descriptions column={2}>
							<Descriptions.Item label={t("replica.voting")}>
								{row.eligibility?.voter == null
									? unknown
									: row.eligibility.voter
										? t("replica.eligible")
										: t("replica.ineligible")}
							</Descriptions.Item>
							<Descriptions.Item label={t("common.commitIndex")}>
								{row.catchUp?.commitIndex ?? unknown}
							</Descriptions.Item>
							<Descriptions.Item label={t("common.term")}>
								{row.term ?? unknown}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.campaign")}>
								{row.eligibility?.campaignEligible == null
									? unknown
									: t(
											row.eligibility.campaignEligible
												? "common.yes"
												: "common.no",
										)}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.lifecycle")}>
								{reason(row.lifecycle)}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.election")}>
								{reason(row.election?.phase)} · {row.election?.round ?? "—"}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.configuration")}>
								{row.configurationLogIndex ?? unknown} ·{" "}
								{row.configurationDigest ?? unknown}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.source")}>
								{row.catchUp?.sourceNodeId ?? unknown} ·{" "}
								{row.catchUp?.sourceTerm ?? unknown}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.durability")}>
								{reason(row.catchUp?.durability)}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.instance")}>
								{row.incarnation ?? unknown}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.readiness")}>
								{reason(row.readiness?.reason)}
							</Descriptions.Item>
							<Descriptions.Item label={t("replica.sources")}>
								{row.catchUp?.samples?.map((sample) => (
									<div key={sample.component}>
										{sample.component}: {sample.nodeId} · {sample.observedAt} ·{" "}
										{sample.ageMillis ?? unknown} ms
									</div>
								))}
							</Descriptions.Item>
						</Descriptions>
					),
				}}
			/>
		</ApiState>
	);
}

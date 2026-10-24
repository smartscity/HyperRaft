import {
	ModalForm,
	PageContainer,
	ProCard,
	ProDescriptions,
	ProFormDependency,
	ProFormSelect,
	ProFormSwitch,
	ProFormText,
	ProTable,
} from "@ant-design/pro-components";
import { useQuery } from "@tanstack/react-query";
import { useIntl, useParams } from "@umijs/max";
import { Alert, Button, Space, Tabs } from "antd";
import ApiState, { ApiGap } from "@/components/ApiState";
import { useConfirmMutation, useMutationNavigate } from "@/components/Mutation";
import ReplicaStateTable from "@/components/ReplicaStateTable";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

type MembershipValues = API.MembershipChange;
const actions: API.MembershipChange["action"][] = [
	"ADD_LEARNER",
	"REMOVE_LEARNER",
	"PROMOTE_LEARNER",
	"ADD_VOTER",
	"REMOVE_VOTER",
	"REPLACE_VOTER",
];

function PlacementTab({
	groupId,
	group,
}: {
	groupId: string;
	group: API.Group;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const query = useQuery({
		queryKey: ["placement", groupId],
		queryFn: () => admin.placement(1, 1, groupId),
		staleTime: 5_000,
	});
	const target = query.data?.targets?.find((item) => item.groupId === groupId);
	return (
		<ApiState
			loading={query.isLoading}
			error={query.error}
			retry={() => query.refetch()}
		>
			<Space direction="vertical" size="middle" style={{ width: "100%" }}>
				<Alert type="info" showIcon message={t("placement.note")} />
				<ProCard split="vertical">
					<ProCard title={t("common.actual")}>
						<ProDescriptions
							column={1}
							dataSource={group}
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
			</Space>
		</ApiState>
	);
}

export default function GroupDetail() {
	const { groupId = "" } = useParams<{ groupId: string }>();
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const navigate = useMutationNavigate();
	const confirm = useConfirmMutation();
	const query = useQuery({
		queryKey: ["group", groupId],
		queryFn: () => admin.group(groupId),
		enabled: !!groupId,
		refetchInterval: 10_000,
	});
	const group = query.data;
	const capabilities = useQuery({
		queryKey: ["control-capabilities", groupId],
		queryFn: () => admin.capabilities(groupId),
		staleTime: 30_000,
		retry: false,
	});
	return (
		<PageContainer title={t("groups.detail")} subTitle={groupId}>
			<ApiState
				loading={query.isLoading}
				error={query.error}
				retry={() => query.refetch()}
			>
				{group && (
					<Space direction="vertical" size="large" style={{ width: "100%" }}>
						{group.membershipKind === "JOINT" && (
							<Alert
								type="warning"
								showIcon
								message={t("groups.jointNotice")}
							/>
						)}
						{capabilities.data?.control?.["rebalance-plan-v1"] ===
							"SUPPORTED" && (
							<Alert
								type="info"
								showIcon
								message={t("rebalance.saved.legacyPaused")}
							/>
						)}
						<Space wrap>
							<ModalForm<MembershipValues>
								title={t("groups.changeMembership")}
								trigger={
									<Button
										disabled={
											group.membershipKind === "JOINT" ||
											capabilities.data?.control?.["rebalance-plan-v1"] ===
												"SUPPORTED"
										}
									>
										{t("groups.changeMembership")}
									</Button>
								}
								modalProps={{
									destroyOnHidden: true,
									okText: t("common.confirm"),
									cancelText: t("common.cancel"),
								}}
								onFinish={async (values) => {
									const change =
										values.action === "REPLACE_VOTER"
											? values
											: { action: values.action, target: values.target };
									confirm(
										t("groups.changeMembership"),
										intl.formatMessage(
											{ id: "groups.membershipConfirm" },
											{
												action: t(`action.${values.action}`),
												target: values.target,
												groupId,
											},
										),
										() => admin.changeMembership(groupId, change),
									);
									return false;
								}}
							>
								<ProFormSelect
									name="action"
									label={t("groups.action")}
									rules={[{ required: true }]}
									options={actions.map((value) => ({
										value,
										label: t(`action.${value}`),
									}))}
								/>
								<ProFormDependency name={["action"]}>
									{({ action }) => (
										<>
											{[
												"REMOVE_LEARNER",
												"PROMOTE_LEARNER",
												"REMOVE_VOTER",
											].includes(action) ? (
												<ProFormSelect
													name="target"
													label={t("common.target")}
													rules={[{ required: true }]}
													options={
														(action === "REMOVE_VOTER"
															? group.voters
															: group.learners
														)?.map((value) => ({ value, label: value })) || []
													}
												/>
											) : (
												<ProFormText
													name="target"
													label={t("common.target")}
													rules={[{ required: true, max: 256 }]}
												/>
											)}
											{action === "REPLACE_VOTER" && (
												<>
													<ProFormSelect
														name="source"
														label={t("groups.source")}
														rules={[{ required: true }]}
														options={
															group.voters?.map((value) => ({
																value,
																label: value,
															})) || []
														}
													/>
													<ProFormSwitch
														name="retainSourceAsLearner"
														label={t("groups.retainSource")}
													/>
												</>
											)}
										</>
									)}
								</ProFormDependency>
							</ModalForm>
							<ModalForm<{ target: string }>
								title={t("groups.transfer")}
								modalProps={{
									okText: t("common.confirm"),
									cancelText: t("common.cancel"),
								}}
								trigger={
									<Button
										disabled={
											group.membershipKind === "JOINT" ||
											capabilities.data?.control?.["transfer-ticket-v1"] !==
												"SUPPORTED"
										}
									>
										{t("groups.transfer")}
									</Button>
								}
								onFinish={(values) =>
									navigate(() => admin.transfer(groupId, values.target))
								}
							>
								<Alert
									type="info"
									showIcon
									message={t("groups.transferNotice")}
								/>
								<ProFormSelect
									name="target"
									label={t("common.target")}
									rules={[{ required: true }]}
									options={(group.voters || [])
										.filter((id) => id !== group.leader)
										.map((value) => ({ value, label: value }))}
								/>
							</ModalForm>
							<Button
								onClick={() =>
									confirm(
										intl.formatMessage(
											{ id: "snapshots.confirm" },
											{ groupId },
										),
										t("snapshots.impact"),
										() => admin.triggerSnapshot(groupId),
									)
								}
							>
								{t("snapshots.trigger")}
							</Button>
						</Space>
						<Tabs
							items={[
								{
									key: "overview",
									label: t("menu.overview"),
									children: (
										<ProCard>
											<ProDescriptions
												column={2}
												dataSource={group}
												columns={[
													{
														title: t("common.groupId"),
														dataIndex: "groupId",
														render: (_, row) => (
															<ResourceId value={row.groupId} />
														),
													},
													{
														title: t("common.leader"),
														dataIndex: "leader",
														render: (_, row) => (
															<ResourceId value={row.leader} />
														),
													},
													{
														title: t("common.term"),
														dataIndex: "term",
														render: (_, row) => (
															<span className="mgt-mono">{row.term}</span>
														),
													},
													{
														title: t("common.membership"),
														dataIndex: "membershipKind",
														render: (_, row) => (
															<StatusTag value={row.membershipKind} />
														),
													},
													{
														title: t("groups.membershipIndex"),
														dataIndex: "membershipIndex",
													},
													{
														title: t("common.commitIndex"),
														dataIndex: "commitIndex",
													},
													{
														title: t("common.appliedIndex"),
														dataIndex: "appliedIndex",
													},
													{
														title: t("common.voters"),
														dataIndex: "voters",
														render: (_, row) => row.voters?.length ?? 0,
													},
													{
														title: t("common.learners"),
														dataIndex: "learners",
														render: (_, row) => row.learners?.length ?? 0,
													},
												]}
											/>
										</ProCard>
									),
								},
								{
									key: "members",
									label: t("groups.members"),
									children: <ReplicaStateTable groupId={groupId} />,
								},
								{
									key: "snapshot",
									label: t("menu.snapshots"),
									children: (
										<ProCard>
											<ProDescriptions
												column={2}
												dataSource={group.snapshot ?? undefined}
												columns={[
													{
														title: t("common.status"),
														dataIndex: "present",
														render: (_, row) =>
															row.present ? (
																<StatusTag value="ACTIVE" />
															) : (
																t("snapshots.absent")
															),
													},
													{
														title: t("snapshots.index"),
														dataIndex: "lastIncludedIndex",
													},
													{
														title: t("snapshots.term"),
														dataIndex: "lastIncludedTerm",
													},
													{
														title: t("snapshots.bytes"),
														dataIndex: "payloadBytes",
													},
												]}
											/>
										</ProCard>
									),
								},
								{
									key: "placement",
									label: t("menu.placement"),
									children: (
										<Space direction="vertical" style={{ width: "100%" }}>
											<Button
												href={`/rebalance?groupId=${encodeURIComponent(groupId)}`}
											>
												{t("rebalance.saved.create")}
											</Button>
											<PlacementTab groupId={groupId} group={group} />
										</Space>
									),
								},
								{
									key: "operations",
									label: t("menu.operations"),
									children: (
										<ProTable<API.Operation>
											scroll={{ x: 650 }}
											rowKey="operationId"
											search={false}
											options={{ reload: true }}
											pagination={{
												defaultPageSize: 20,
												pageSizeOptions: [20, 50, 100],
												showSizeChanger: true,
											}}
											request={async (params) => {
												const page = await admin.operations(
													params.current,
													params.pageSize,
													{ groupId },
												);
												return {
													data: page.items,
													total: page.total,
													success: true,
												};
											}}
											columns={[
												{
													title: t("common.operation"),
													dataIndex: "operationId",
													render: (_, row) => (
														<a href={`/operations/${row.operationId}`}>
															{row.operationId}
														</a>
													),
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
									),
								},
								{
									key: "diagnostics",
									label: t("menu.diagnostics"),
									children: <ApiGap />,
								},
							]}
						/>
					</Space>
				)}
			</ApiState>
		</PageContainer>
	);
}

import {
	PageContainer,
	ProCard,
	ProDescriptions,
	ProForm,
	ProFormText,
} from "@ant-design/pro-components";
import { useIntl } from "@umijs/max";
import { useQuery } from "@tanstack/react-query";
import { Alert, Space } from "antd";
import { useState } from "react";
import ApiState from "@/components/ApiState";
import NodeTelemetryPanel from "@/components/NodeTelemetryPanel";
import ResourceId from "@/components/ResourceId";
import StatusTag from "@/components/StatusTag";
import { admin } from "@/services/admin";

export default function Diagnostics() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const [nodeId, setNodeId] = useState<string>();
	const [groupId, setGroupId] = useState<string>();
	const query = useQuery({
		queryKey: ["diagnostics", groupId],
		queryFn: () => admin.diagnostics(groupId || ""),
		enabled: !!groupId,
	});
	return (
		<PageContainer title={t("diagnostics.title")}>
			<Space direction="vertical" size="large" style={{ width: "100%" }}>
				<Alert type="info" showIcon message={t("diagnostics.note")} />
				<ProCard title={t("diagnostics.node")}>
					<ProForm<{ nodeId: string }>
						layout="inline"
						onFinish={async (values) => {
							setNodeId(values.nodeId);
							return true;
						}}
					>
						<ProFormText
							name="nodeId"
							label={t("common.nodeId")}
							rules={[{ required: true, max: 256 }]}
						/>
					</ProForm>
				</ProCard>
				{nodeId && <NodeTelemetryPanel key={nodeId} nodeId={nodeId} />}
				<ProCard title={t("diagnostics.group")}>
					<ProForm<{ groupId: string }>
						layout="inline"
						onFinish={async (values) => {
							setGroupId(values.groupId);
							return true;
						}}
					>
						<ProFormText
							name="groupId"
							label={t("common.group")}
							rules={[{ required: true, max: 256 }]}
						/>
					</ProForm>
				</ProCard>
				{groupId && (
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
										title: t("common.group"),
										dataIndex: "groupId",
										render: (_, row) => <ResourceId value={row.groupId} />,
									},
									{
										title: t("common.leader"),
										dataIndex: "leader",
										render: (_, row) => <ResourceId value={row.leader} />,
									},
									{
										title: t("common.membership"),
										dataIndex: "membershipKind",
										render: (_, row) => (
											<StatusTag value={row.membershipKind} />
										),
									},
									{ title: t("common.term"), dataIndex: "term" },
									{ title: t("common.commitIndex"), dataIndex: "commitIndex" },
									{
										title: t("common.appliedIndex"),
										dataIndex: "appliedIndex",
									},
								]}
							/>
						</ProCard>
					</ApiState>
				)}
			</Space>
		</PageContainer>
	);
}

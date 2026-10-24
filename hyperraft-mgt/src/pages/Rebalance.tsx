import { PageContainer, ProCard } from "@ant-design/pro-components";
import { useQuery } from "@tanstack/react-query";
import { history, useIntl, useLocation } from "@umijs/max";
import { Alert, Button, Form, Select, Space, Switch, message } from "antd";
import { useRef, useState } from "react";
import ApiState from "@/components/ApiState";
import RebalancePlanReview from "@/components/RebalancePlanReview";
import { admin } from "@/services/admin";
import { rebalancePlans } from "@/services/rebalance";

/** Explicitly creates an immutable preview; visiting or refreshing this page only reads. */
export default function Rebalance() {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const location = useLocation();
	const params = new URLSearchParams(location.search);
	const planId = params.get("planId");
	const groupId = params.get("groupId");
	const [loading, setLoading] = useState(false);
	const pending = useRef<{ fingerprint: string; key: string } | undefined>(
		undefined,
	);
	const capabilities = useQuery({
		queryKey: ["control-capabilities", groupId],
		queryFn: () => admin.capabilities(groupId || undefined),
		retry: false,
		enabled: !planId,
	});
	const groups = useQuery({
		queryKey: ["rebalance-groups"],
		queryFn: () => admin.groups(1, 100),
		retry: false,
		enabled: !groupId && !planId,
	});
	const nodes = useQuery({
		queryKey: ["rebalance-nodes"],
		queryFn: () => admin.nodes(1, 100),
		retry: false,
		enabled: !groupId && !planId,
	});
	const supported =
		capabilities.data?.control?.["rebalance-plan-v1"] === "SUPPORTED";
	const preview = async (values: {
		groupIds: string[];
		excludedNodes?: string[];
		allowTransfer?: boolean;
	}) => {
		const request: API.RebalanceCreate = {
			groupIds: values.groupIds,
			constraints: { excludedNodes: values.excludedNodes || [] },
			transferPolicy: {
				maxTransfersPerGroup: values.allowTransfer ? "1" : "0",
			},
		};
		const fingerprint = JSON.stringify(request);
		if (pending.current?.fingerprint !== fingerprint)
			pending.current = { fingerprint, key: crypto.randomUUID() };
		setLoading(true);
		try {
			const plan = await rebalancePlans.create(request, pending.current.key);
			pending.current = undefined;
			history.replace(`/rebalance?planId=${encodeURIComponent(plan.planId)}`);
		} catch {
			message.error(t("rebalance.saved.previewFailed"));
		} finally {
			setLoading(false);
		}
	};
	return (
		<PageContainer title={t("rebalance.title")}>
			<Space direction="vertical" size="large" style={{ width: "100%" }}>
				{!planId && (
					<ApiState
						loading={capabilities.isLoading}
						error={capabilities.error}
						retry={() => capabilities.refetch()}
					>
						{!supported ? (
							<Alert
								type="info"
								showIcon
								message={t("rebalance.saved.unavailable")}
							/>
						) : (
							<ProCard title={t("rebalance.saved.create")}>
								<Alert
									showIcon
									type="info"
									message={t("rebalance.saved.previewNotice")}
								/>
								<Form
									layout="vertical"
									initialValues={{
										groupIds: groupId ? [groupId] : [],
										allowTransfer: true,
									}}
									onFinish={preview}
									style={{ marginTop: 20 }}
								>
									<Form.Item
										name="groupIds"
										label={t("rebalance.saved.scope")}
										rules={[
											{ required: true },
											{ type: "array", min: 1, max: 128 },
										]}
									>
										<Select
											mode="tags"
											tokenSeparators={[","]}
											options={groups.data?.items.map((value) => ({
												value,
												label: value,
											}))}
											placeholder={t("rebalance.saved.groupPlaceholder")}
										/>
									</Form.Item>
									<Form.Item
										name="excludedNodes"
										label={t("rebalance.saved.exclude")}
									>
										<Select
											mode="tags"
											options={nodes.data?.items.map((value) => ({
												value,
												label: value,
											}))}
										/>
									</Form.Item>
									<Form.Item
										name="allowTransfer"
										valuePropName="checked"
										label={t("rebalance.saved.allowTransfer")}
									>
										<Switch />
									</Form.Item>
									<Button htmlType="submit" type="primary" loading={loading}>
										{t("rebalance.saved.create")}
									</Button>
								</Form>
							</ProCard>
						)}
					</ApiState>
				)}
				{planId && <RebalancePlanReview key={planId} planId={planId} />}
			</Space>
		</PageContainer>
	);
}

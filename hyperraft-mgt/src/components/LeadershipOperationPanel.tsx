import { ProCard, ProDescriptions } from "@ant-design/pro-components";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useIntl } from "@umijs/max";
import { Alert, Button, Modal, Space } from "antd";
import { useRef } from "react";
import ApiState from "@/components/ApiState";
import { admin } from "@/services/admin";

/** Keeps recovery explicit; mounting, refreshing and polling only read durable state. */
export default function LeadershipOperationPanel({
	operationId,
}: {
	operationId: string;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	const queryClient = useQueryClient();
	const pollStarted = useRef(Date.now());
	const query = useQuery({
		queryKey: ["leadership", operationId],
		queryFn: () => admin.leadership(operationId),
		retry: false,
		refetchInterval: (result) =>
			Date.now() - pollStarted.current < 35_000 &&
			(result.state.data?.attemptActive ||
				result.state.data?.phase !== "FINISHED")
				? 1_000
				: false,
	});
	const detail = query.data;
	const modes = detail?.allowedRecoveryModes || [];
	const refresh = async () => {
		pollStarted.current = Date.now();
		await query.refetch();
		await queryClient.invalidateQueries({
			queryKey: ["operation", operationId],
		});
		await queryClient.invalidateQueries({
			queryKey: ["operation-history", operationId],
		});
	};
	const recover = (mode: API.TransferRecoveryRequest["mode"]) => {
		Modal.confirm({
			title: t(`leadership.action.${mode}`),
			content: t(
				mode === "REVALIDATE_TERM"
					? "leadership.writeImpact"
					: "leadership.recoveryNotice",
			),
			okText: t("common.confirm"),
			cancelText: t("common.cancel"),
			okButtonProps: { danger: mode === "REVALIDATE_TERM" },
			onOk: async () => {
				await admin.recoverLeadership(
					operationId,
					mode,
					mode === "REVALIDATE_TERM"
						? detail?.operationRevision || undefined
						: undefined,
				);
				await refresh();
			},
		});
	};
	return (
		<ProCard title={t("leadership.title")}>
			<ApiState
				loading={query.isLoading}
				error={query.error}
				retry={() => refresh()}
			>
				{detail && (
					<Space direction="vertical" size="middle" style={{ width: "100%" }}>
						<Alert
							showIcon
							type={detail.retryAdmission === "ALLOWED" ? "success" : "info"}
							message={t(
								detail.retryAdmission === "ALLOWED"
									? "leadership.allowed"
									: "leadership.blocked",
							)}
							description={t("leadership.admissionNotice")}
						/>
						<ProDescriptions
							column={{ xs: 1, sm: 1, md: 2 }}
							dataSource={detail}
							columns={[
								{ title: t("common.target"), dataIndex: "target" },
								{ title: t("leadership.source"), dataIndex: "sourceLeader" },
								{ title: t("leadership.sourceTerm"), dataIndex: "sourceTerm" },
								{
									title: t("leadership.phase"),
									dataIndex: "phase",
									render: (_, row) =>
										row.phase ? t(`leadership.phase.${row.phase}`) : "—",
								},
								{
									title: t("common.result"),
									dataIndex: "result",
									render: (_, row) =>
										row.result ? t(`leadership.result.${row.result}`) : "—",
								},
								{ title: t("leadership.reason"), dataIndex: "reason" },
								{
									title: t("leadership.resolution"),
									dataIndex: "resolution",
									render: (_, row) =>
										row.resolution
											? t(`leadership.resolution.${row.resolution}`)
											: "—",
								},
								{
									title: t("leadership.observed"),
									dataIndex: "observedLeader",
								},
								{
									title: t("leadership.observedTerm"),
									dataIndex: "observedTerm",
								},
								{ title: t("leadership.observedAt"), dataIndex: "observedAt" },
							]}
						/>
						<Alert
							type="info"
							message={t("leadership.sampleNotice")}
							description={
								detail.recovery
									? `${t("leadership.lastRecovery")}: ${detail.recovery.mode} · ${detail.recovery.state} · ${detail.recovery.outcome}`
									: undefined
							}
						/>
						<Space wrap>
							<Button onClick={() => refresh()}>
								{t("leadership.refresh")}
							</Button>
							{detail.phase === "PREPARED" && (
								<Button
									disabled={detail.attemptActive}
									onClick={() =>
										Modal.confirm({
											title: t("groups.transfer"),
											content: t("groups.transferNotice"),
											okText: t("common.confirm"),
											cancelText: t("common.cancel"),
											onOk: async () => {
												await admin.executeTransfer(operationId);
												await refresh();
											},
										})
									}
								>
									{t("leadership.executePrepared")}
								</Button>
							)}
							{(["CHECK", "RETIRE", "REVALIDATE_TERM"] as const).map((mode) => (
								<Button
									key={mode}
									danger={mode === "REVALIDATE_TERM"}
									disabled={detail.attemptActive || !modes.includes(mode)}
									onClick={() => recover(mode)}
								>
									{t(`leadership.action.${mode}`)}
								</Button>
							))}
						</Space>
					</Space>
				)}
			</ApiState>
		</ProCard>
	);
}

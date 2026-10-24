import { useIntl } from "@umijs/max";
import { Alert, Space } from "antd";

/** Displays bounded sampled diagnostics; no conflict field is execution authority. */
export default function RebalanceConflictNotice({
	failure,
}: {
	failure?: API.RebalanceFailure | null;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	if (!failure) return null;
	const conflict = failure.conflict;
	return (
		<Alert
			showIcon
			type="warning"
			message={t("rebalance.conflict.title")}
			description={
				<Space direction="vertical" style={{ overflowWrap: "anywhere" }}>
					<span>{failure.code}</span>
					{conflict && (
						<>
							<span>{`${conflict.kind} · ${conflict.resource} · ${conflict.field}`}</span>
							<span>{`${t("rebalance.conflict.expected")}: ${conflict.expected}`}</span>
							<span>{`${t("rebalance.conflict.actual")}: ${conflict.actual}`}</span>
						</>
					)}
					{failure.blockingOperationId && (
						<a href={`/operations/${failure.blockingOperationId}`}>
							{t("rebalance.conflict.blocker")}
						</a>
					)}
					<span>{t("rebalance.conflict.notice")}</span>
				</Space>
			}
		/>
	);
}

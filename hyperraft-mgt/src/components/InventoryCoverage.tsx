import { useIntl } from "@umijs/max";
import { Alert } from "antd";

export default function InventoryCoverage({
	data,
}: {
	data?: API.InventorySummary;
}) {
	const intl = useIntl();
	if (!data) return null;
	return (
		<Alert
			showIcon
			type={data.countsComplete ? "info" : "warning"}
			message={intl.formatMessage(
				{ id: "inventory.coverage" },
				{ fresh: data.freshGroups ?? 0, total: data.configuredGroups ?? 0 },
			)}
			description={
				<>
					{intl.formatMessage({ id: "inventory.note" })}{" "}
					{data.refreshing &&
						intl.formatMessage({ id: "inventory.refreshing" })}{" "}
					{!data.completeGroupInventory &&
						intl.formatMessage({ id: "inventory.partial" })}
				</>
			}
		/>
	);
}

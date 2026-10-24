import { useIntl } from "@umijs/max";
import { Tag } from "antd";

const colors: Record<string, string> = {
	ACTIVE: "green",
	HEALTHY: "success",
	DEGRADED: "warning",
	UNHEALTHY: "error",
	FRESH: "success",
	STALE: "warning",
	AVAILABLE: "success",
	REFRESHING: "processing",
	INVALID_RESPONSE: "error",
	TOO_LARGE: "warning",
	RUNNING: "processing",
	PENDING: "default",
	SUCCEEDED: "success",
	FAILED: "error",
	CANCELLED: "default",
	CANCEL_REQUESTED: "warning",
	INDETERMINATE: "warning",
	DRAINING: "warning",
	UNAVAILABLE: "error",
	UNKNOWN: "default",
	STABLE: "success",
	JOINT: "warning",
	VOTER: "blue",
	LEARNER: "cyan",
	LEADER: "blue",
	FOLLOWER: "default",
	CANDIDATE: "processing",
};

export default function StatusTag({ value }: { value?: string | null }) {
	const intl = useIntl();
	const status = value || "UNKNOWN";
	return (
		<Tag color={colors[status] || "default"}>
			{intl.formatMessage({ id: `status.${status}`, defaultMessage: status })}
		</Tag>
	);
}

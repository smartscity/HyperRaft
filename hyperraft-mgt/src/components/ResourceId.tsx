import { Typography } from "antd";

export default function ResourceId({ value }: { value?: string | null }) {
	return value ? (
		<Typography.Text className="mgt-mono" copyable>
			{value}
		</Typography.Text>
	) : (
		<span className="mgt-muted">—</span>
	);
}

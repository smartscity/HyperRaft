import { useIntl } from "@umijs/max";
import { Alert, Button, Result, Skeleton } from "antd";
import type { ReactNode } from "react";

export default function ApiState({
	loading,
	error,
	retry,
	children,
}: {
	loading?: boolean;
	error?: unknown;
	retry?: () => void;
	children: ReactNode;
}) {
	const intl = useIntl();
	const t = (id: string) => intl.formatMessage({ id });
	if (loading) return <Skeleton active paragraph={{ rows: 5 }} />;
	if (error)
		return (
			<Result
				status="error"
				title={t("common.error")}
				extra={retry && <Button onClick={retry}>{t("common.retry")}</Button>}
			/>
		);
	return <>{children}</>;
}

export function ApiGap({ children }: { children?: ReactNode }) {
	const intl = useIntl();
	return (
		<Alert
			type="info"
			showIcon
			message={children || intl.formatMessage({ id: "common.notExposed" })}
		/>
	);
}

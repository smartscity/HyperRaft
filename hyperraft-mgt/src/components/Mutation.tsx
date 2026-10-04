import { history, useIntl } from "@umijs/max";
import { message, Modal } from "antd";
import type { ReactNode } from "react";

export function useMutationNavigate() {
	const intl = useIntl();
	return async (run: () => Promise<API.Operation>) => {
		try {
			const operation = await run();
			if (!operation.operationId) throw new Error("MISSING_OPERATION_ID");
			history.push(`/operations/${encodeURIComponent(operation.operationId)}`);
			return true;
		} catch {
			message.error(intl.formatMessage({ id: "common.error" }));
			return false;
		}
	};
}

export function useConfirmMutation() {
	const intl = useIntl();
	const navigate = useMutationNavigate();
	return (
		title: string,
		content: ReactNode,
		run: () => Promise<API.Operation>,
	) => {
		Modal.confirm({
			title,
			content,
			okText: intl.formatMessage({ id: "common.confirm" }),
			cancelText: intl.formatMessage({ id: "common.cancel" }),
			onOk: () => navigate(run),
		});
	};
}

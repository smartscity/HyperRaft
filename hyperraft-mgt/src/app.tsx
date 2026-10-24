import { GlobalOutlined } from "@ant-design/icons";
import {
	enUSIntl,
	ProConfigProvider,
	zhCNIntl,
} from "@ant-design/pro-components";
import {
	getIntl,
	setLocale,
	type RequestConfig,
	type RunTimeLayoutConfig,
} from "@umijs/max";
import { Button, ConfigProvider, message, Result } from "antd";
import enUS from "antd/locale/en_US";
import zhCN from "antd/locale/zh_CN";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { Component, type ReactNode } from "react";

const queryClient = new QueryClient({
	defaultOptions: {
		queries: { staleTime: 5_000, retry: 1, refetchOnWindowFocus: true },
	},
});

export function rootContainer(container: ReactNode) {
	const chinese = getIntl().locale === "zh-CN";
	return (
		<ConfigProvider locale={chinese ? zhCN : enUS}>
			<ProConfigProvider intl={chinese ? zhCNIntl : enUSIntl}>
				<QueryClientProvider client={queryClient}>
					<ConsoleErrorBoundary>{container}</ConsoleErrorBoundary>
				</QueryClientProvider>
			</ProConfigProvider>
		</ConfigProvider>
	);
}

class ConsoleErrorBoundary extends Component<
	{ children: ReactNode },
	{ failed: boolean }
> {
	state = { failed: false };

	static getDerivedStateFromError() {
		return { failed: true };
	}

	render() {
		if (!this.state.failed) return this.props.children;
		return (
			<Result
				status="error"
				title={getIntl().formatMessage({ id: "common.error" })}
				extra={
					<Button onClick={() => window.location.reload()}>
						{getIntl().formatMessage({ id: "common.retry" })}
					</Button>
				}
			/>
		);
	}
}

export const request: RequestConfig = {
	errorConfig: {
		errorHandler: (error) => {
			if (
				(error as { response?: { status?: number } }).response?.status !== 404
			) {
				message.error(getIntl().formatMessage({ id: "common.error" }));
			}
			throw error;
		},
	},
};

export const layout: RunTimeLayoutConfig = () => ({
	title: "HyperRaft MGT",
	logo: false,
	actionsRender: () => [
		<Button
			key="language"
			icon={<GlobalOutlined />}
			type="text"
			aria-label="Switch language / 切换语言"
			onClick={() =>
				setLocale(getIntl().locale === "en-US" ? "zh-CN" : "en-US")
			}
		>
			{getIntl().locale === "en-US" ? "中文" : "EN"}
		</Button>,
	],
});

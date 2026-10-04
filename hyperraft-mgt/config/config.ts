import { defineConfig } from "@umijs/max";
import routes from "./routes";

const backend = process.env.ADMIN_API_BASE_URL;
const key = process.env.HYPERRAFT_ADMIN_KEY;

export default defineConfig({
	title: "HyperRaft MGT",
	hash: true,
	esbuildMinifyIIFE: true,
	routes,
	layout: {
		title: "HyperRaft MGT",
		locale: true,
		navTheme: "light",
		layout: "side",
	},
	locale: {
		default: "en-US",
		antd: true,
		baseNavigator: true,
		useLocalStorage: true,
	},
	antd: {
		configProvider: {
			theme: {
				token: {
					colorPrimary: "#007AFF",
					colorBgLayout: "#F5F5F7",
					borderRadius: 12,
					fontFamily:
						'-apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif',
				},
				components: {
					Card: { borderRadiusLG: 16 },
					Button: { controlHeight: 36 },
				},
			},
		},
	},
	request: {},
	plugins: ["@umijs/max-plugin-openapi"],
	openAPI: [
		{
			schemaPath: require("node:path").join(__dirname, "admin-api.json"),
			requestLibPath: "import { request } from '@umijs/max'",
			mock: false,
		},
	],
	proxy:
		backend && key
			? {
					"/api/v1": {
						target: backend,
						changeOrigin: true,
						headers: { Authorization: `Bearer ${key}` },
					},
				}
			: {},
});

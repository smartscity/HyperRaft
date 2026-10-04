export default [
	{ path: "/", name: "overview", icon: "dashboard", component: "./Overview" },
	{
		path: "/cluster",
		name: "cluster",
		icon: "cluster",
		component: "./Cluster",
	},
	{ path: "/nodes", name: "nodes", icon: "hdd", component: "./Nodes" },
	{ path: "/nodes/:nodeId", component: "./NodeDetail", hideInMenu: true },
	{ path: "/groups", name: "groups", icon: "appstore", component: "./Groups" },
	{ path: "/groups/:groupId", component: "./GroupDetail", hideInMenu: true },
	{
		path: "/operations",
		name: "operations",
		icon: "history",
		component: "./Operations",
	},
	{
		path: "/operations/:operationId",
		component: "./OperationDetail",
		hideInMenu: true,
	},
	{
		path: "/placement",
		name: "placement",
		icon: "deploymentUnit",
		component: "./Placement",
	},
	{
		path: "/rebalance",
		name: "rebalance",
		icon: "swap",
		component: "./Rebalance",
	},
	{
		path: "/snapshots",
		name: "snapshots",
		icon: "camera",
		component: "./Snapshots",
	},
	{
		path: "/diagnostics",
		name: "diagnostics",
		icon: "fileSearch",
		component: "./Diagnostics",
	},
	{ path: "*", component: "./NotFound", layout: false },
];

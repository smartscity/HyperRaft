import { describe, expect, it } from "vitest";
import en from "../src/locales/en-US";
import zh from "../src/locales/zh-CN";
import routes from "../config/routes";
import contract from "../config/admin-api.json";
import { pageParams, toPage } from "../src/services/pagination";

describe("MGT contracts", () => {
	it("keeps English and Chinese message keys complete", () => {
		expect(Object.keys(en).sort()).toEqual(Object.keys(zh).sort());
		expect(en["menu.overview"]).toBeTruthy();
		expect(zh["menu.overview"]).toBeTruthy();
	});

	it("registers the required pages and deep links without an auth route", () => {
		const paths = routes.map((route) => route.path);
		for (const path of [
			"/",
			"/cluster",
			"/nodes",
			"/nodes/:nodeId",
			"/groups",
			"/groups/:groupId",
			"/operations",
			"/operations/:operationId",
			"/placement",
			"/rebalance",
			"/snapshots",
			"/diagnostics",
		]) {
			expect(paths).toContain(path);
		}
		expect(
			paths.every((path) => !path.includes("login") && !path.includes("auth")),
		).toBe(true);
	});

	it("maps ProTable current/pageSize to bounded backend offset/limit", () => {
		expect(pageParams(1, 20)).toEqual({ offset: 0, limit: 20 });
		expect(pageParams(3, 50)).toEqual({ offset: 100, limit: 50 });
		expect(pageParams(2, 500)).toEqual({ offset: 100, limit: 100 });
		expect(toPage({ items: ["n1"], total: 51 }, 3, 20)).toEqual({
			items: ["n1"],
			total: 51,
			current: 3,
			pageSize: 20,
		});
	});

	it("includes only implemented Admin API routes", () => {
		const paths = Object.keys(contract.paths);
		expect(paths).toContain("/api/v1/placement/preview");
		expect(paths).toContain("/api/v1/operations/{operationId}");
		expect(paths).not.toContain("/api/v1/releases");
		expect(paths).not.toContain("/api/v1/routing");
		expect(paths).not.toContain("/api/v1/storage");
	});
});

it("maps inventory filtering and sorting to a bounded server query", async () => {
	const { inventoryParams } = await import("../src/services/pagination");
	expect(
		inventoryParams(
			{
				current: 2,
				pageSize: 50,
				search: "node",
				state: "",
				health: "UNKNOWN",
			},
			{ leaderCount: "descend" },
		),
	).toEqual({
		offset: 50,
		limit: 50,
		search: "node",
		health: "UNKNOWN",
		sortField: "leaderCount",
		sortOrder: "desc",
	});
	expect(
		inventoryParams({ membership: undefined, leader: "" }, { groupId: null }),
	).toEqual({ offset: 0, limit: 20 });
});

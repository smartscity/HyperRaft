import { describe, expect, it, vi } from "vitest";

vi.mock("../src/services/hyperraft-mgt", () => ({
	default: { drainNode: { drainNode: vi.fn() }, getNode: { getNode: vi.fn() } },
}));

import generated from "../src/services/hyperraft-mgt";
import { admin } from "../src/services/admin";

describe("Admin service adapter", () => {
	it("encodes path IDs and reuses the idempotency key after an ambiguous response", async () => {
		const getNode = vi.mocked(generated.getNode.getNode);
		getNode.mockResolvedValue({ nodeId: "node?one" });
		await admin.node("node?one");
		expect(getNode).toHaveBeenCalledWith({ nodeId: "node%3Fone" });

		const drain = vi.mocked(generated.drainNode.drainNode);
		drain.mockRejectedValueOnce(new Error("response lost"));
		drain.mockResolvedValueOnce({ operationId: "first" });
		drain.mockResolvedValueOnce({ operationId: "second" });
		await expect(admin.drain("node?one")).rejects.toThrow("response lost");
		await expect(admin.drain("node?one")).resolves.toMatchObject({
			operationId: "first",
		});
		await expect(admin.drain("node?one")).resolves.toMatchObject({
			operationId: "second",
		});
		const first = drain.mock.calls[0][1]?.headers?.["Idempotency-Key"];
		const retry = drain.mock.calls[1][1]?.headers?.["Idempotency-Key"];
		const next = drain.mock.calls[2][1]?.headers?.["Idempotency-Key"];
		expect(first).toBe(retry);
		expect(next).not.toBe(first);
	});
});

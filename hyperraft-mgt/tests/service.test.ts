import { describe, expect, it, vi } from "vitest";

vi.mock("../src/services/hyperraft-mgt", () => ({
	default: {
		drainNode: { drainNode: vi.fn() },
		getNode: { getNode: vi.fn() },
		getGroupReplicaState: { getGroupReplicaState: vi.fn() },
	},
}));

import { admin } from "../src/services/admin";
import generated from "../src/services/hyperraft-mgt";

describe("Admin service adapter", () => {
	it("binds Replica pages to one view and retains large indices as strings", async () => {
		const read = vi.mocked(generated.getGroupReplicaState.getGroupReplicaState);
		const replicas: API.ReplicaState[] = Array.from(
			{ length: 100 },
			(_, index) => ({
				nodeId: `n${index}`,
				role: "LEARNER",
				catchUp: {
					phase: "UNKNOWN",
					matchIndex: "9007199254740993",
					barrierIndex: null,
				},
			}),
		);
		read.mockResolvedValueOnce({
			schemaVersion: 1,
			viewId: "v1",
			total: 101,
			replicas,
		});
		read.mockResolvedValueOnce({
			schemaVersion: 1,
			viewId: "v1",
			total: 101,
			replicas: [{ nodeId: "n100", role: "FOLLOWER" }],
		});
		const result = await admin.replicaState("g/1");
		expect(read).toHaveBeenNthCalledWith(2, {
			groupId: "g%2F1",
			offset: 100,
			limit: 100,
			viewId: "v1",
		});
		expect(result.replicas).toHaveLength(101);
		expect(result.replicas[0].catchUp?.matchIndex).toBe("9007199254740993");
		read.mockResolvedValueOnce({
			schemaVersion: 1,
			viewId: "v1",
			total: 101,
			replicas,
		});
		read.mockResolvedValueOnce({
			schemaVersion: 1,
			viewId: "v2",
			total: 101,
			replicas: [],
		});
		await expect(admin.replicaState("g/1")).rejects.toThrow("VIEW_EXPIRED");
	});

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

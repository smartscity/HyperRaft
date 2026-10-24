import { describe, expect, it, vi } from "vitest";
import { executeWithLookup } from "../src/services/rebalance";

describe("saved Rebalance execution", () => {
	it("looks up the original binding after a lost response without a second POST", async () => {
		const ports = {
			execute: vi.fn().mockRejectedValue(new Error("reply lost")),
			plan: vi.fn().mockResolvedValue({ operationId: "bound-operation" }),
			operation: vi.fn().mockResolvedValue({ operationId: "bound-operation" }),
		};
		expect(await executeWithLookup(ports)).toEqual({
			operationId: "bound-operation",
		});
		expect(ports.execute).toHaveBeenCalledTimes(1);
		expect(ports.plan).toHaveBeenCalledTimes(1);
		expect(ports.operation).toHaveBeenCalledExactlyOnceWith("bound-operation");
	});

	it("preserves a stale-plan rejection when no operation was admitted", async () => {
		const failure = new Error("REPLAN_REQUIRED");
		const ports = {
			execute: vi.fn().mockRejectedValue(failure),
			plan: vi.fn().mockResolvedValue({ operationId: null }),
			operation: vi.fn(),
		};
		await expect(executeWithLookup(ports)).rejects.toBe(failure);
		expect(ports.execute).toHaveBeenCalledTimes(1);
		expect(ports.operation).not.toHaveBeenCalled();
	});

	it("does not send another mutation when both execution and lookup are unreachable", async () => {
		const ports = {
			execute: vi.fn().mockRejectedValue(new Error("unreachable")),
			plan: vi.fn().mockRejectedValue(new Error("lookup unreachable")),
			operation: vi.fn(),
		};
		await expect(executeWithLookup(ports)).rejects.toThrow(
			"lookup unreachable",
		);
		expect(ports.execute).toHaveBeenCalledTimes(1);
		expect(ports.operation).not.toHaveBeenCalled();
	});
});

describe("typed Rebalance rejection", () => {
	it("retains exact large versions and the readable blocking operation", async () => {
		const { rebalanceFailure } = await import("../src/services/rebalance");
		const details = {
			code: "REPLAN_REQUIRED",
			conflict: {
				kind: "GROUP",
				resource: "g1",
				field: "configurationLogIndex",
				expected: "9007199254740999",
				actual: "9007199254741001",
			},
		};
		expect(rebalanceFailure({ response: { data: details } })).toEqual(details);
		expect(
			rebalanceFailure({
				response: {
					data: { code: "OPERATION_CONFLICT", blockingOperationId: "parent" },
				},
			}),
		).toEqual({ code: "OPERATION_CONFLICT", blockingOperationId: "parent" });
		expect(rebalanceFailure(new Error("connection lost"))).toEqual({
			code: "UNKNOWN_REQUEST_OUTCOME",
		});
	});
});

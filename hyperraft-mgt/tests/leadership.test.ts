import { afterEach, describe, expect, it, vi } from "vitest";
import { prepareAndExecute } from "../src/services/leadership";

describe("one-attempt leadership action", () => {
	afterEach(() => vi.useRealTimers());

	it("executes the persisted ID once and returns it after a lost execute response", async () => {
		const ports = {
			prepare: vi
				.fn()
				.mockResolvedValue({ operationId: "one", phase: "PREPARED" }),
			read: vi.fn(),
			execute: vi.fn().mockRejectedValue(new Error("reply lost")),
		};
		expect(await prepareAndExecute(ports)).toMatchObject({
			operationId: "one",
		});
		expect(ports.prepare).toHaveBeenCalledTimes(1);
		expect(ports.execute).toHaveBeenCalledExactlyOnceWith("one");
		expect(ports.read).not.toHaveBeenCalled();
	});

	it("does not execute a late preparation or open an unbounded read loop", async () => {
		vi.useFakeTimers({ toFake: ["setTimeout", "performance"] });
		const ports = {
			prepare: vi.fn().mockImplementation(async () => {
				await new Promise((resolve) => setTimeout(resolve, 18_001));
				return { operationId: "late", phase: "PREPARED" };
			}),
			read: vi.fn(),
			execute: vi.fn(),
		};
		const late = prepareAndExecute(ports);
		await vi.advanceTimersByTimeAsync(18_001);
		await late;
		expect(ports.execute).not.toHaveBeenCalled();
		ports.prepare.mockResolvedValue({
			operationId: "pending",
			phase: "PREPARING",
		});
		ports.read.mockResolvedValue({
			operationId: "pending",
			phase: "PREPARING",
		});
		const pending = prepareAndExecute(ports);
		await vi.advanceTimersByTimeAsync(6_000);
		await pending;
		expect(ports.read).toHaveBeenCalledTimes(20);
		expect(ports.execute).not.toHaveBeenCalled();
	});
});

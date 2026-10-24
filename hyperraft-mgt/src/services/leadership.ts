/**
 * One user action may prepare, read its receipt, and execute that exact ID once.
 * Losing an execute response still returns the known operation for inspection.
 */
export async function prepareAndExecute(ports: {
	prepare: () => Promise<API.LeadershipOperation>;
	read: (id: string) => Promise<API.LeadershipOperation>;
	execute: (id: string) => Promise<API.LeadershipOperation>;
}): Promise<API.LeadershipOperation> {
	const deadline = performance.now() + 18_000;
	let operation = await ports.prepare();
	const id = operation.operationId;
	if (!id) throw new Error("MISSING_OPERATION_ID");
	for (
		let reads = 0;
		reads < 20 &&
		operation.phase === "PREPARING" &&
		performance.now() < deadline;
		reads++
	) {
		await new Promise((resolve) => setTimeout(resolve, 250));
		if (performance.now() >= deadline) return operation;
		try {
			operation = await ports.read(id);
		} catch {
			return operation;
		}
	}
	if (
		operation.phase !== "PREPARED" ||
		operation.attemptActive ||
		performance.now() >= deadline
	) {
		return operation;
	}
	try {
		return await ports.execute(id);
	} catch {
		// The detail page reads the durable result. Never issue another execute here.
		return operation;
	}
}

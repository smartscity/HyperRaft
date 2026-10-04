import assert from "node:assert/strict";
import { spawn, execFileSync } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { createServer as createHttpsServer } from "node:https";
import { createServer as createNetServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

function listen(server, host = "127.0.0.1") {
	return new Promise((resolve) =>
		server.listen(0, host, () => resolve(server.address().port)),
	);
}

async function freePort() {
	const probe = createNetServer();
	const port = await listen(probe);
	await new Promise((resolve) => probe.close(resolve));
	return port;
}

async function ready(child) {
	await new Promise((resolve, reject) => {
		const timer = setTimeout(
			() => reject(new Error("MGT start timeout")),
			10_000,
		);
		child.stdout.on("data", (chunk) => {
			if (chunk.toString().includes("HyperRaft MGT listening")) {
				clearTimeout(timer);
				resolve();
			}
		});
		child.once("exit", (code) => {
			clearTimeout(timer);
			reject(new Error(`MGT exited: ${code}`));
		});
	});
}

const directory = await mkdtemp(join(tmpdir(), "hyperraft-mgt-e2e-"));
const cert = join(directory, "cert.pem");
const keyFile = join(directory, "key.pem");
let backend;
let mgt;
try {
	execFileSync(
		"openssl",
		[
			"req",
			"-x509",
			"-newkey",
			"rsa:2048",
			"-nodes",
			"-keyout",
			keyFile,
			"-out",
			cert,
			"-days",
			"1",
			"-subj",
			"/CN=localhost",
			"-addext",
			"subjectAltName=DNS:localhost,IP:127.0.0.1",
		],
		{ stdio: "ignore" },
	);
	const seen = [];
	backend = createHttpsServer(
		{ key: await readFile(keyFile), cert: await readFile(cert) },
		async (request, response) => {
			const chunks = [];
			for await (const chunk of request) chunks.push(chunk);
			seen.push({
				path: request.url,
				authorization: request.headers.authorization,
				idempotency: request.headers["idempotency-key"],
				body: Buffer.concat(chunks).toString(),
			});
			const path = new URL(request.url, "https://localhost");
			const nodes = ["node-1", "node-2", "node-3"];
			const groups = ["group-1", "group-2"];
			const paged = (items) => ({
				items: items.slice(
					Number(path.searchParams.get("offset") || 0),
					Number(path.searchParams.get("offset") || 0) +
						Number(path.searchParams.get("limit") || 20),
				),
				total: items.length,
			});
			let payload;
			if (request.method === "POST") {
				payload = {
					operationId: "11111111-1111-1111-1111-111111111111",
					status: "PENDING",
				};
			} else if (path.pathname === "/api/v1/nodes") {
				payload = paged(nodes);
			} else if (path.pathname === "/api/v1/groups") {
				payload = paged(groups);
			} else {
				payload = {
					clusterId: "test-cluster",
					nodeCount: 3,
					groupCount: 2,
					health: "UNKNOWN",
				};
			}
			response.writeHead(request.method === "POST" ? 202 : 200, {
				"Content-Type": "application/json",
			});
			response.end(JSON.stringify(payload));
		},
	);
	const backendPort = await listen(backend);
	const mgtPort = await freePort();
	const credential = "k".repeat(40);
	mgt = spawn(process.execPath, ["server.mjs"], {
		cwd: new URL("..", import.meta.url),
		env: {
			...process.env,
			NODE_EXTRA_CA_CERTS: cert,
			ADMIN_API_BASE_URL: `https://127.0.0.1:${backendPort}`,
			HYPERRAFT_ADMIN_KEY: credential,
			MGT_LISTEN_PORT: String(mgtPort),
			MGT_LISTEN_HOST: "127.0.0.1",
		},
		stdio: ["ignore", "pipe", "pipe"],
	});
	await ready(mgt);
	const base = `http://127.0.0.1:${mgtPort}`;
	const cluster = await fetch(`${base}/api/v1/cluster`, {
		headers: { Authorization: "Bearer browser-value" },
	});
	assert.equal(cluster.status, 200);
	assert.equal((await cluster.json()).clusterId, "test-cluster");
	assert.equal(seen[0].authorization, `Bearer ${credential}`);
	const nodePage = await fetch(`${base}/api/v1/nodes?offset=1&limit=1`);
	assert.deepEqual((await nodePage.json()).items, ["node-2"]);
	const groupPage = await fetch(`${base}/api/v1/groups?offset=1&limit=1`);
	assert.deepEqual((await groupPage.json()).items, ["group-2"]);
	const mutation = await fetch(`${base}/api/v1/groups/g1/snapshots`, {
		method: "POST",
		headers: {
			"Idempotency-Key": "console-attempt",
			"Content-Type": "application/json",
		},
	});
	assert.equal(mutation.status, 202);
	assert.equal((await mutation.json()).status, "PENDING");
	assert.equal(seen[3].idempotency, "console-attempt");
	const deepLink = await fetch(`${base}/groups/g1`);
	assert.equal(deepLink.status, 200);
	assert.match(await deepLink.text(), /HyperRaft MGT/);
	const rejected = await fetch(`${base}/api/v1/%2e%2e/cluster`);
	assert.notEqual(rejected.status, 200);
	process.stdout.write(
		"MGT proxy E2E passed: HTTPS backend credential, mutation key, deep link, path rejection\n",
	);
	if (process.env.MGT_VISUAL === "1") {
		process.stdout.write(`MGT visual preview: ${base}\n`);
		await new Promise((resolve) => process.once("SIGTERM", resolve));
	}
} finally {
	mgt?.kill();
	if (backend) await new Promise((resolve) => backend.close(resolve));
	await rm(directory, { recursive: true, force: true });
}

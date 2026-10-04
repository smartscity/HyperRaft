import { createServer } from "node:http";
import { stat } from "node:fs/promises";
import { createReadStream } from "node:fs";
import { resolve, extname, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";

const root = resolve(fileURLToPath(new URL("./dist/", import.meta.url)));
const backend = process.env.ADMIN_API_BASE_URL;
const key = process.env.HYPERRAFT_ADMIN_KEY;
const host = process.env.MGT_LISTEN_HOST || "127.0.0.1";
const port = Number(process.env.MGT_LISTEN_PORT || "8181");

if (
	!backend ||
	!key ||
	key.length < 32 ||
	!Number.isInteger(port) ||
	port < 1 ||
	port > 65535
) {
	throw new Error(
		"ADMIN_API_BASE_URL, HYPERRAFT_ADMIN_KEY (at least 32 characters), and a valid MGT_LISTEN_PORT are required",
	);
}
const upstream = new URL(backend);
if (
	upstream.protocol !== "https:" ||
	upstream.username ||
	upstream.password ||
	upstream.search ||
	upstream.hash
) {
	throw new Error("ADMIN_API_BASE_URL must be a fixed HTTPS origin");
}

const types = {
	".html": "text/html; charset=utf-8",
	".js": "text/javascript; charset=utf-8",
	".css": "text/css; charset=utf-8",
	".svg": "image/svg+xml",
	".png": "image/png",
	".ico": "image/x-icon",
	".woff2": "font/woff2",
};

function fail(response, status, code) {
	response.writeHead(status, {
		"Content-Type": "application/json; charset=utf-8",
		"Cache-Control": "no-store",
	});
	response.end(
		JSON.stringify({ code, message: code, retryable: status >= 500 }),
	);
}

async function proxy(request, response, path) {
	if (
		path.length > 2048 ||
		!["GET", "POST", "DELETE"].includes(request.method)
	) {
		fail(response, 400, "INVALID_REQUEST");
		return;
	}
	const chunks = [];
	let size = 0;
	for await (const chunk of request) {
		size += chunk.length;
		if (size > 16 * 1024) {
			fail(response, 413, "REQUEST_TOO_LARGE");
			return;
		}
		chunks.push(chunk);
	}
	const headers = { Authorization: `Bearer ${key}` };
	const idempotency = request.headers["idempotency-key"];
	if (typeof idempotency === "string") headers["Idempotency-Key"] = idempotency;
	if (request.method === "POST") headers["Content-Type"] = "application/json";
	const target = new URL(path, upstream);
	if (
		target.origin !== upstream.origin ||
		!target.pathname.startsWith("/api/v1/")
	) {
		fail(response, 400, "INVALID_REQUEST");
		return;
	}
	const disconnected = new AbortController();
	response.once("close", () => disconnected.abort());
	try {
		const result = await fetch(target, {
			method: request.method,
			headers,
			body: chunks.length ? Buffer.concat(chunks) : undefined,
			signal: AbortSignal.any([
				AbortSignal.timeout(30_000),
				disconnected.signal,
			]),
		});
		response.writeHead(result.status, {
			"Content-Type":
				result.headers.get("content-type") || "application/json; charset=utf-8",
			"Cache-Control": "no-store",
			"X-Content-Type-Options": "nosniff",
		});
		if (result.body) await pipeline(Readable.fromWeb(result.body), response);
		else response.end();
	} catch {
		if (response.headersSent) response.end();
		else fail(response, 502, "ADMIN_API_UNAVAILABLE");
	}
}

async function staticFile(response, path) {
	const clean = decodeURIComponent(path);
	const candidate = resolve(root, `.${clean}`);
	if (candidate !== root && !candidate.startsWith(`${root}${sep}`)) {
		fail(response, 404, "NOT_FOUND");
		return;
	}
	let file = candidate;
	try {
		if (!(await stat(file)).isFile()) file = resolve(root, "index.html");
	} catch {
		file = resolve(root, "index.html");
	}
	try {
		const info = await stat(file);
		response.writeHead(200, {
			"Content-Type": types[extname(file)] || "application/octet-stream",
			"Content-Length": info.size,
			"Cache-Control":
				extname(file) === ".html"
					? "no-store"
					: "public, max-age=31536000, immutable",
			"X-Content-Type-Options": "nosniff",
			"Content-Security-Policy":
				"default-src 'self'; connect-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'",
		});
		await pipeline(createReadStream(file), response);
	} catch {
		if (response.headersSent) response.destroy();
		else fail(response, 404, "NOT_FOUND");
	}
}

const server = createServer(async (request, response) => {
	try {
		const path = request.url || "/";
		if (path.startsWith("/api/v1/")) await proxy(request, response, path);
		else if (request.method === "GET" && !path.startsWith("/api/")) {
			await staticFile(response, new URL(path, "http://local").pathname);
		} else fail(response, 404, "NOT_FOUND");
	} catch {
		if (!response.headersSent) fail(response, 400, "INVALID_REQUEST");
		else response.end();
	}
});
server.requestTimeout = 15_000;
server.headersTimeout = 10_000;
server.maxHeadersCount = 32;
server.maxConnections = 128;
server.listen(port, host, () => {
	process.stdout.write(`HyperRaft MGT listening on ${host}:${port}\n`);
});

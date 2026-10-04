# HyperRaft MGT deployment configuration

The optional `hyperraft-mgt` directory is a standalone Node/React application
and is not part of Gradle. Use Node 22 or later and pnpm. Build with
`pnpm install`, `pnpm openapi`, and `pnpm build`, then run `pnpm serve`.

| Variable | Meaning |
| --- | --- |
| `ADMIN_API_BASE_URL` | Fixed HTTPS origin of the Control Admin API. Required for production proxy and local development proxy. |
| `HYPERRAFT_ADMIN_KEY` | Existing backend credential loaded only by the Node proxy. Required; minimum 32 characters. Never put it in an Umi `define`/browser environment variable. |
| `MGT_LISTEN_HOST` | Production proxy bind host, default `127.0.0.1`. |
| `MGT_LISTEN_PORT` | Production proxy port, default `8181`. |

The production MGT listener is HTTP on loopback by default. Terminate
operator-facing TLS and enforce operator network access at a deployment ingress.
The proxy verifies the Admin API's HTTPS certificate with Node's default trust
store, forwards only `/api/v1/` GET/POST/DELETE, strips browser credentials,
limits request size and duration, and supplies the backend bearer key. It is
not an authentication system. Do not expose an unauthenticated MGT listener to
an untrusted network. Backend authorization remains active.

The browser uses same-origin `/api/v1` only. Local `max dev` uses Umi's proxy
with the same environment variables; production does not depend on that proxy.
See [MGT ownership](../04-Module-Architecture/18-MGT.md) and
[Control Admin API](../05-Code-Level-Design/12-Control-Plane/05-Admin-API.md).

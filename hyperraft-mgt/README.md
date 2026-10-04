# HyperRaft MGT

Independent Ant Design Pro v6 / React 19 / Umi Max 4 Console for the existing
Control Admin API. There is no login or frontend RBAC. Every browser request
goes to the same-origin MGT proxy, which supplies a deployment key to the
backend. Keep the listener on a trusted operator network.

## Develop

Use Node 22 or newer and pnpm. Set `ADMIN_API_BASE_URL` to the Control HTTPS
origin and `HYPERRAFT_ADMIN_KEY` to a provisioned Control API key (see
`.env.example` for names, never commit a real key).

```sh
pnpm install
pnpm openapi
pnpm dev
```

## Verify and serve

```sh
pnpm typecheck
pnpm lint
pnpm format:check
pnpm test
pnpm test:e2e
pnpm build
pnpm serve
```

`test:e2e` exercises the production proxy against a local TLS Admin API
fixture, including credential forwarding, bounded list paging, mutation
idempotency headers, and deep links. Browser-to-real-cluster mutation flows
were also verified against the local Aeron integration cluster: snapshot,
leadership transfer, rebalance, and node drain each reached a successful
Operation result. This is development verification; deployment still requires
an operator-managed Control endpoint and key.

`pnpm serve` binds `127.0.0.1:8181` unless `MGT_LISTEN_HOST` and
`MGT_LISTEN_PORT` specify another address. The Node proxy is for operator
networks behind a TLS ingress; it does not implement user authentication.

The checked `config/admin-api.json` mirrors the current Java Admin API. The
`src/services/hyperraft-mgt` directory is generated with `pnpm openapi`.
Node/Group summary sorting and filters are unavailable because the API only
lists IDs. See the [design notes](../docs/05-Code-Level-Design/16-MGT/00-Overview.md)
for all backend gaps and scope limits.

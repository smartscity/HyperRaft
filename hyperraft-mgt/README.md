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
pnpm exec max setup
pnpm typecheck
pnpm lint
pnpm format:check
pnpm test
pnpm build
pnpm test:e2e
pnpm serve
```

`test:e2e` exercises the production proxy against a local TLS Admin API
fixture, including credential forwarding, bounded list paging, mutation
idempotency headers, and deep links. Browser-to-real-cluster mutation flows
were also verified against the local Aeron integration cluster: snapshot,
leadership transfer, rebalance, and node drain each reached a successful
Operation result. This is development verification; deployment still requires
an operator-managed Control endpoint and key.

For repeatable proxy-to-real-cluster acceptance, build this Console and run
from the repository root:

```sh
./gradlew :hyperraft-integration-test:operationsAcceptance -PmgtNode=/absolute/path/to/node --offline --no-daemon -PincludeBenchmark=false
```

This uses the production proxy and TLS Control listener, an ephemeral trusted
certificate, six real-Aeron nodes and two Groups. Leadership, Membership,
Snapshot, drain and Rebalance are confirmed through actual state; Server-local
scrapes verify Snapshot emission and drained Group-gauge removal. Java tests
do not require Node unless this separate task is selected. No certificate
verification is disabled. It additionally verifies sampled summary queries,
telemetry, operation events and partial inventory during a real node outage.
This task does not automate browser rendering. For a bounded manual browser
review, pass `-PmgtBrowserSeconds=900`; the test writes `browser-ready.json`
under `hyperraft-integration-test/build/operations-acceptance`. Creating the
`browser-release` marker there ends the hold; it also expires after 900 seconds.

`pnpm serve` binds `127.0.0.1:8181` unless `MGT_LISTEN_HOST` and
`MGT_LISTEN_PORT` specify another address. The Node proxy is for operator
networks behind a TLS ingress; it does not implement user authentication.

The checked `config/admin-api.json` mirrors the current Java Admin API. The
`src/services/hyperraft-mgt` directory is generated with `pnpm openapi`.
The generation script invokes the OpenAPI generator bundled with the existing
Max plugin and preserves schema `nullable` values, including nested fields.
Use that script instead of `max openapi`, whose plugin wrapper omits this hook.

The Group Members tab reads the versioned S1 state API. It displays one role
and separate catch-up evidence, keeps 64-bit indices as decimal strings, and
binds paginated rows to one `viewId`. Missing evidence stays unknown. State
observation support does not imply that ticketed transfer/recovery is available;
the capabilities endpoint reports those features independently.
Node/Group summaries support backend filtering, sorting and pagination.
Overview uses sampled role counts with explicit unknown/stale coverage, operation
details show bounded event histories, and node diagnostics/storage show existing
Server exporter data through Control. Configure optional `telemetryOrigins` in
the [Control launch configuration](../docs/03-Configuration/10-Control-Plane.md);
missing origins display NOT_CONFIGURED. Service publishing remains manual. See the [design notes](../docs/05-Code-Level-Design/16-MGT/00-Overview.md)
for all backend gaps and scope limits.

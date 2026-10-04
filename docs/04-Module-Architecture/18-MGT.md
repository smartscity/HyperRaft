# 04.18 hyperraft-mgt

## Responsibility

`hyperraft-mgt` is an optional independent React application for development,
testing, and operations. It displays Control Admin API state and submits
operator intent. It does not own Raft state, Placement decisions, Rebalance
steps, Membership transitions, authentication, users, or roles.

## Boundary

The browser calls only same-origin `/api/v1` routes. Generated OpenAPI request
functions are consumed through one `src/services/admin.ts` mapper. Umi Max
owns route, locale, and ProLayout lifecycle. ProTable owns main list pagination;
the service mapper converts `current/pageSize` to the Admin API's `offset/limit`.
Node and Group inventories remain ID-only because the Admin API exposes no
server-side summary, filter, or count-sort contract. Missing fields are shown
as unknown, not inferred from desired Placement or Control operation state.

The production `server.mjs` serves the compiled assets and proxies a fixed
HTTPS Admin API origin. It supplies the deployment's existing Admin API key
from an environment variable; the browser neither receives nor stores that
key. The process has no login or frontend authorization model. Deploy it only
on a trusted operator network or behind an operator-controlled ingress. The
backend still authenticates and authorizes every proxied API request.

## Dependency direction

```text
hyperraft-mgt browser
    -> same-origin MGT proxy
    -> versioned Control Admin API
    -> hyperraft-client control boundary
```

The Gradle Java modules do not depend on the MGT application. The standalone
MGT can be removed without affecting Cluster operation. The legacy thin
Control Dashboard remains a separate Control API client; MGT does not import
it or expose it as a user/account system.

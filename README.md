# Heimdall

Heimdall is a multi-tenant API gateway. Each organization (tenant) publishes its own backends
behind one shared gateway, under its own path prefix (`/<org-slug>/...`). Its admins manage
routes, API keys and policies in a web console, and they see the traffic their routes carry.

- **Routing and proxying.** Path patterns, path rewriting, header rules, per-route timeouts,
  and no redirects followed.
- **Per-route policies.** API keys with scopes, Redis rate limits, and idempotent `POST` replay.
- **Live configuration.** A change in the control plane reaches every gateway instance through
  Kafka within seconds, and a periodic reload catches anything missed.
- **Usage analytics.** Every proxied request becomes an access event in Kafka. Analytics stores
  it in MongoDB and serves traffic, latency percentiles, outcomes and per-request lookups.
- **Audit and isolation.** Every admin change is audited. Tenants can only read and change their
  own organization's data.

## Live demo

Runs on free tiers (Vercel, Render, TiDB Cloud, Aiven, MongoDB Atlas): see
[docs/08-deploying-the-live-demo.md](docs/08-deploying-the-live-demo.md). The servers sleep when idle,
so the first request can take a minute or two.

<!-- Add the links once deployed:
- Admin console: https://<your-project>.vercel.app
- Gateway: https://<gateway>.onrender.com
-->

## Architecture

```mermaid
flowchart LR
    subgraph clients[Clients]
        api[API consumers]
        admin[Tenant and platform admins<br/>browser]
    end

    subgraph edge[Data plane]
        gw[smart-gateway-service<br/>:8080]
    end

    subgraph control[Control plane]
        mgmt[api-management-service<br/>:8081]
        ui[heimdall-ui<br/>:5173]
    end

    an[analytics-service<br/>:8082]

    mysql[(MySQL<br/>routes, orgs, keys, audit)]
    redis[(Redis<br/>rate limits, idempotency,<br/>login throttle)]
    kafka{{Kafka}}
    mongo[(MongoDB<br/>access events)]
    backends[Tenant backends]

    api -- "/&lt;org&gt;/... + X-API-Key" --> gw
    gw -- proxied request --> backends
    gw <--> redis
    gw -- "GET /api/gateway/routes, api-keys<br/>(service account JWT)" --> mgmt

    admin --> ui
    ui -. "REST + JWT" .-> mgmt
    ui -. "REST + JWT" .-> an

    mgmt <--> mysql
    mgmt <--> redis
    mgmt -- "gateway-configuration-events<br/>(after commit)" --> kafka
    kafka -- "reload signal" --> gw
    gw -- "gateway-access-events" --> kafka
    kafka -- "batch consumer<br/>(DLT for bad records)" --> an
    an <--> mongo
    an -- "GET /.well-known/jwks.json" --> mgmt
```

| Service | Port (metrics) | Role | Store |
|---|---|---|---|
| `api-management-service` | 8081 (9081) | Control plane: organizations, tenant admins, routes, API keys, audit log. Issues RS256 JWTs and publishes their public keys. | MySQL (Flyway) |
| `smart-gateway-service` | 8080 (9080) | Data plane: matches requests to routes, enforces auth, rate limits and idempotency, and proxies to the backend. | Redis |
| `analytics-service` | 8082 (9082) | Consumes access events and serves usage analytics. | MongoDB |
| `heimdall-ui` | 5173 | Admin console (React). Calls management and analytics directly from the browser. | none |

The three Spring Boot 4 / Java 21 services are independent Maven projects, each with its own
`./mvnw`. There is no parent POM.

### A request through the gateway

1. **Path checks.** Ambiguous encodings (`%2f`, dot segments, `;`, `//`) are rejected, not
   normalized.
2. **Route match.** The most specific matching pattern wins.
3. **Method check.** A method the route doesn't allow gets 405.
4. **API key** (on `API_KEY` routes). The key must belong to the route's organization and carry
   the required scopes. The SHA-256 hash is compared in constant time. The gateway answers 401
   for a missing or unknown key, 403 for another organization's key or a missing scope.
5. **Rate limit.** A fixed 60 s window per route and per client (the API key, or else the IP),
   counted by an atomic Lua script in Redis.
6. **Idempotency** (POST, when the route enables it). The first request with an
   `Idempotency-Key` claims the key. Its response is stored and replayed to retries. The same
   key with a different body gets 422.
7. **SSRF re-check.** The resolved target address is checked again against the blocklist.
8. **Forward.** Hop-by-hop and spoofable headers are removed and header rules are applied. The
   request goes out over HTTP/1.1 with the route's timeout, and redirects are not followed.
9. **Response.** The target's status and body are relayed unchanged. Response header rules are
   applied and rate-limit headers added.

Every exit records an outcome (`FORWARDED`, `RATE_LIMITED`, `API_KEY_INVALID`,
`TARGET_TIMEOUT`, …). The outcome appears in the access log, the access event and the metrics.

## Running it

### Everything in containers

```bash
cp .env.example .env                     # then replace every change-me value
./scripts/generate-jwt-key.sh            # paste its GATEKEEPER_JWT_PRIVATE_KEY= line into .env
docker compose --profile app up -d --build
```

- Admin console: <http://localhost:5173>. Sign in as `platform-admin` with
  `GATEKEEPER_PLATFORM_ADMIN_PASSWORD`.
- Gateway: <http://localhost:8080>.
- Add `--profile demo` for an echo backend at `http://demo-target:8080`, which routes can target.
- Add `--profile observability` for Prometheus at <http://127.0.0.1:9090>, scraping all three
  services.

### For development

```bash
docker compose up -d                     # Redis, Kafka, MongoDB (add --profile mysql for MySQL on 3307)
cd api-management-service && ./mvnw spring-boot:run      # first: the gateway loads routes from it
cd smart-gateway-service  && ./mvnw spring-boot:run
cd analytics-service      && ./mvnw spring-boot:run
cd heimdall-ui && npm install && npm run dev
```

All services read the repo-root `.env`. Real environment variables take precedence over it.
Every setting is a `GATEKEEPER_*` variable, documented in [`.env.example`](.env.example).
Secrets have no defaults, and management refuses to start on a placeholder or weak value.

To try a route by hand:
1. Run `docker compose --profile demo up -d`.
2. Add `localhost:9000` to `GATEKEEPER_TARGET_ALLOWED_HOSTS`.
3. Point a route at `http://localhost:9000`.

## Tests

| Suite | Command | Needs |
|---|---|---|
| Unit and integration tests, per service | `./mvnw test` in the service's directory | Docker for the integration tests |
| Admin UI | `npm test` in `heimdall-ui` | none |
| End to end | `docker compose --profile app build`, then `./mvnw test` in `e2e-tests` | Docker |

The integration tests start real MySQL, Redis, Kafka and MongoDB through Testcontainers, using
the same images as compose. **They are skipped, not failed, when Docker isn't running**, so a
green build without Docker has not run them.

The end-to-end suite runs the built images on one Docker network:
1. The platform admin creates an organization.
2. The tenant creates a route and an API key.
3. The change reaches the gateway over Kafka.
4. A request is proxied to an echo backend.
5. Its access event reaches analytics over Kafka.
6. The tenant reads the event back by correlation ID.

The suite also checks metrics, JSON logs and the JWKS endpoint, and it tests the UI image's
nginx headers.

## Observability

- **Correlation IDs.** Every service accepts `X-Correlation-ID` (`[A-Za-z0-9-]{8,64}`) or
  generates one. The ID goes into the logs (MDC), onto the proxied request, into the access
  event (as a Kafka header) and into audit records. The UI shows it on every error, so one ID
  ties together the browser, the gateway, the backend, analytics and the audit log.
- **Logs.** Logs are human-readable by default. With `GATEKEEPER_LOG_FORMAT=ecs` (the default in
  the images) each line is a JSON object, with `correlationId` as a field.
- **Metrics.** Prometheus format at `/actuator/prometheus`, on each service's metrics port:

| Metric | What it shows |
|---|---|
| `heimdall_gateway_requests_seconds{outcome,status,organization,route}` | Every gateway request, as a histogram: rate limits, auth failures, timeouts and errors are outcomes |
| `heimdall_gateway_upstream_seconds{outcome,organization,route}` | Time spent waiting for the backend, so gateway overhead and backend slowness can be told apart |
| `heimdall_gateway_access_events_dropped_total`, `_failed_total`, `_queued` | Analytics events lost to a full queue or Kafka errors |
| `heimdall_gateway_routes`, `heimdall_gateway_api_keys` | Configuration the gateway currently holds |
| `heimdall_gateway_config_age_seconds`, `heimdall_gateway_config_failed_reloads_total` | How stale that configuration is |
| `heimdall_management_logins_total{outcome}` | Successful, invalid, throttled and blocked sign-ins |
| `heimdall_analytics_events_stored_total`, `_dead_lettered_total` | Analytics ingestion |

Tags come from configuration (route and organization ids), never from request URLs, so the
number of series is bounded by the number of routes.

## Threat model

### What is protected

- **Tenant isolation.** A tenant must never see, change or route into another tenant's data or
  traffic.
- **Upstream credentials.** Header rules can inject secrets into the requests forwarded to a
  tenant's backend.
- **The token signing key.** Whoever holds it can act as any user, including the platform admin.
- **Tenant API keys** and the system account passwords.
- **The internal network.** The gateway makes outbound requests, so it must not become a way
  into management, the databases or cloud metadata endpoints.
- **The audit trail and usage data.**

### Trust boundaries

1. **Internet to gateway.** Anyone can send requests.
2. **Browser to management and analytics.** Requests carry a bearer JWT. CORS allows only the
   configured UI origins.
3. **Gateway to tenant backends.** The targets are chosen by tenants, so they are untrusted.
4. **Services to infrastructure** (MySQL, Redis, Kafka, MongoDB). This is a private network.
5. **Tenant admin to platform.** A tenant admin is authenticated but untrusted with respect to
   other tenants.

### Threats and mitigations

| Threat | Mitigation |
|---|---|
| **Forged or replayed admin tokens** | RS256 signatures. The private key lives only in management, and analytics verifies with the public keys from `/.well-known/jwks.json`. Only RS256 is accepted, so `alg: none` and HS256-with-the-public-key tokens are rejected. Tokens must carry the right issuer, audience and expiry and are valid for 15 minutes. |
| **A revoked user keeps access** | Management checks the user's current state and `token_version` on every request. A disable, deletion, role change or password reset bumps the version, which revokes existing tokens. |
| **Credential stuffing on login** | Throttled per username and per IP in Redis. bcrypt runs for unknown and disabled users too, so response timing doesn't reveal which usernames exist. Failed sign-ins are audited and counted in metrics. |
| **Weak or default secrets** | No defaults: a missing secret stops startup. Management refuses placeholder passwords and JWT keys under 2048 bits. System account passwords are reset from the environment at every start. |
| **Cross-tenant access** | Tenant endpoints never take an organization id from the request. It comes from the token, and every query is scoped by it. Routes must live under `/<own-slug>/`, slugs can't change, and equivalent path patterns are rejected. Analytics pins tenants to their token's organization. |
| **SSRF through route targets** | Loopback, private, link-local, metadata, reserved and NAT64 addresses are rejected when a route is saved. The gateway checks the resolved address again before each connection, which defeats DNS rebinding, and it follows no redirects. Development targets must be allow-listed explicitly. |
| **Header injection and spoofing** | Header rules can't use hop-by-hop or gateway-reserved names, and CR/LF are rejected. The gateway removes client `X-Forwarded-*`, `Forwarded`, `X-API-Key` and `X-Correlation-ID` before forwarding, then sets its own. |
| **Leaking upstream secrets to tenants** | REQUEST header values are never returned by the tenant API, not even in version history. Only the gateway's service account receives them. |
| **API key theft from the database** | Only a SHA-256 hash and a lookup prefix are stored. The key is shown once, at creation. Keys are revoked, never deleted, so the audit trail stays complete. |
| **Request smuggling and path confusion** | Ambiguous paths (encoded slashes, dot segments, `;`, `//`) are rejected rather than normalized. Bodies are size-capped, and form bodies are never parsed before forwarding. |
| **Resource exhaustion** | Per-route rate limits, request and response size caps, backend timeouts, and a bounded analytics queue that drops events rather than blocking requests. When Redis is unavailable, rate limiting and idempotency fail closed (503). |
| **Duplicate side effects on retry** | Idempotent POST: one in-flight claim per key, the stored response is replayed, and a key reused with a different body gets 422. |
| **Log and header injection through correlation IDs** | Only `[A-Za-z0-9-]{8,64}` is accepted. Anything else is replaced. |
| **XSS and clickjacking in the console** | Production builds ship a strict CSP. Script, style and connect sources are limited to the console and the two APIs. `frame-ancestors 'none'` and `nosniff` are set as headers, and the APIs send `default-src 'none'`. The token lives in memory only, never in storage, and the query cache is cleared on sign-out. |
| **Repudiation of admin actions** | Every admin change and sign-in is audited, successful or not, with actor, organization and correlation ID. Failures are written in a separate transaction so they survive the rollback. |

### Known limitations (accepted for this project's scope)

- **Kafka, Redis, MongoDB and MySQL traffic is unencrypted.** Kafka also has no
  authentication. Compose is for development. A deployment needs TLS and SASL, and the
  infrastructure ports must not be published.
- **Analytics can't check the user database.** A revoked admin's token keeps working there
  until it expires (at most 15 minutes). Analytics is read-only.
- **Metrics ports are unauthenticated.** They bind to `127.0.0.1` outside containers. Inside
  containers they are reachable only on the private network, and they must never be published.
- **Header rule values are stored in plain text in MySQL.** They are masked in every tenant-facing
  response, but not encrypted at rest.
- **The gateway sees the client IP as the TCP peer.** Behind a load balancer, every client would
  share one IP-based rate limit until trusted-proxy handling is configured.
- **Bodies are fully buffered and capped.** Streaming and WebSockets aren't supported.
- **The signing key is rotated by hand** (see `scripts/generate-jwt-key.sh`). There is no key
  management service.

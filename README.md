# ledger-gateway

The API gateway in front of a small ledger system, in Kotlin and Spring WebFlux. It
owns exactly the concerns that belong at the edge — authentication, per-subject rate
limiting, routing and resilience against downstream failure — and nothing about what a
ledger transaction or balance actually means.

It is one of four services:

| Service | Role |
|---|---|
| `ledger-gateway` | this repo — edge: auth, rate limit, routing, resilience |
| `ledger-core` | double-entry posting, Kotlin/Spring, JDBC + Postgres |
| `ledger-query` | read model for balances (referenced by this gateway; not yet built) |
| `ledger-recon` | reconciliation against bank return files, Go |

---

## Architecture

Reactive end to end (WebFlux + Reactor) — the one ledger service where that's actually
justified. A gateway is I/O-bound fan-out to downstream services; it never holds a
database row lock the way `ledger-core` does, so there's no argument here for platform
threads the way there is there.

```mermaid
flowchart LR
    Client[["HTTP client"]]

    subgraph Filters["WebFilter chain, in order"]
        Correlation["CorrelationIdWebFilter<br/>assigns X-Request-Id first"]
        Security["Spring Security<br/>JWT validated against Keycloak JWKS"]
        RateLimit["RateLimitWebFilter<br/>Redis fixed-window counter per subject"]
    end

    subgraph Routing["Routing"]
        Router["RouterConfig<br/>POST /v1/transactions, GET /v1/accounts/id/balance"]
        Handler["CoreTransactionHandler /<br/>AccountBalanceHandler"]
    end

    subgraph Resilience["DownstreamResilienceDecorator"]
        Timeout["TimeLimiter"]
        Breaker["CircuitBreaker"]
        Retry["Retry<br/>ignores CallNotPermittedException"]
    end

    Core[("ledger-core")]
    Query[("ledger-query")]

    Client --> Correlation --> Security --> RateLimit --> Router --> Handler
    Handler --> Timeout --> Breaker --> Retry
    Retry -->|POST| Core
    Retry -->|GET| Query
```

### Request flow, including where it can fail

```mermaid
sequenceDiagram
    participant C as Client
    participant F as Correlation + Security + RateLimit
    participant H as Route handler
    participant R as Resilience decorator
    participant D as Downstream (core / query)

    C->>F: request + Bearer JWT
    alt no/invalid token
        F-->>C: 401 problem+json
    else missing required scope
        F-->>C: 403 problem+json
    else rate limit exceeded
        F-->>C: 429 + Retry-After
    else allowed
        F->>H: forward, X-Request-Id set
        H->>R: decorate(call)
        R->>D: HTTP call (timeout-bounded)
        alt success
            D-->>R: 2xx
            R-->>C: relayed as-is
        else downstream 4xx/5xx
            D-->>R: error response
            R-->>C: relayed unchanged (already problem+json)
        else timeout / circuit open / unreachable
            R-->>C: gateway-owned 503/504 problem+json
        end
    end
```

---

## Configuration

| Variable | Default | Description |
|---|---|---|
| `REDIS_HOST` | `localhost` | Redis host for the rate limiter |
| `REDIS_PORT` | `6379` | Redis port |
| `KEYCLOAK_ISSUER_URI` | `http://localhost:8180/realms/ledger` | OIDC issuer; JWKS is discovered from here |
| `CORE_BASE_URL` | `http://localhost:8081` | ledger-core base URL |
| `CORE_CONNECT_TIMEOUT` | `2s` | TCP connect timeout to ledger-core |
| `CORE_RESPONSE_TIMEOUT` | `3s` | Response timeout; also the time limiter's timeout |
| `CORE_RETRY_MAX_ATTEMPTS` | `3` | Attempts including the first, before giving up |
| `CORE_RETRY_WAIT_DURATION` | `200ms` | Base exponential backoff between retries |
| `CORE_CB_FAILURE_RATE_THRESHOLD` | `50` | % failures in the window that opens the circuit |
| `CORE_CB_SLIDING_WINDOW_SIZE` | `10` | Calls counted per window (also `minimumNumberOfCalls`) |
| `CORE_CB_WAIT_DURATION_OPEN` | `10s` | Time the circuit stays open before half-open |
| `CORE_CB_PERMITTED_CALLS_HALF_OPEN` | `3` | Trial calls allowed while half-open |
| `QUERY_BASE_URL` | `http://localhost:8082` | ledger-query base URL |
| `QUERY_CONNECT_TIMEOUT` | `2s` | Same knobs as `CORE_*`, for ledger-query |
| `QUERY_RESPONSE_TIMEOUT` | `3s` | |
| `QUERY_RETRY_MAX_ATTEMPTS` | `3` | |
| `QUERY_RETRY_WAIT_DURATION` | `200ms` | |
| `QUERY_CB_FAILURE_RATE_THRESHOLD` | `50` | |
| `QUERY_CB_SLIDING_WINDOW_SIZE` | `10` | |
| `QUERY_CB_WAIT_DURATION_OPEN` | `10s` | |
| `QUERY_CB_PERMITTED_CALLS_HALF_OPEN` | `3` | |
| `RATE_LIMIT_CAPACITY` | `100` | Requests allowed per subject per window |
| `RATE_LIMIT_WINDOW_SECONDS` | `60` | Window size for the rate limit counter |
| `LOG_LEVEL` | `INFO` | Log level, root and `dev.danilocordeiro.gateway` |

---

## Quickstart

Docker is the only prerequisite. The stack is self-contained: `core-stub` and
`query-stub` are WireMock instances standing in for `ledger-core` and `ledger-query`,
so it runs without either sibling service built.

```bash
docker compose up --build
```

Get a token from the pre-imported Keycloak realm (two demo clients, each bound to one
scope — see [Design decisions](#design-decisions) for why one client can't do this):

```bash
WRITE_TOKEN=$(curl -s -X POST http://localhost:8180/realms/ledger/protocol/openid-connect/token \
  -d client_id=ledger-writer-demo -d grant_type=password \
  -d username=demo-writer -d password=demo-writer-password | jq -r .access_token)

READ_TOKEN=$(curl -s -X POST http://localhost:8180/realms/ledger/protocol/openid-connect/token \
  -d client_id=ledger-reader-demo -d grant_type=password \
  -d username=demo-reader -d password=demo-reader-password | jq -r .access_token)
```

```bash
curl -s -X POST http://localhost:8080/v1/transactions \
  -H "Authorization: Bearer $WRITE_TOKEN" -H "Content-Type: application/json" \
  -d '{"currency":"BRL","entries":[]}' | jq
# -> 201, relayed from core-stub

curl -s http://localhost:8080/v1/accounts/acc-1/balance \
  -H "Authorization: Bearer $READ_TOKEN" | jq
# -> 200, relayed from query-stub

curl -s -o /dev/null -w '%{http_code}\n' -X POST http://localhost:8080/v1/transactions \
  -H "Authorization: Bearer $READ_TOKEN" -H "Content-Type: application/json" -d '{}'
# -> 403, READ_TOKEN doesn't carry SCOPE_ledger:write
```

Send 105 requests with `WRITE_TOKEN` in a loop and the last 5 come back `429` with a
`Retry-After` header. Stop `core-stub` (`docker compose stop core-stub`) and the next
calls go `503 downstream-unavailable`, then `503 circuit-breaker-open` once the
failure threshold trips — restart it and the circuit recovers on its own.

---

## Design decisions

| Decision | Why | What it costs |
|---|---|---|
| Hand-rolled gateway, not Kong/Envoy | The point of this repo is demonstrating the mechanisms — JWT validation, an atomic Lua rate limiter, resilience composition order — not shipping the fastest path to a working gateway. A real system under time pressure should reach for Kong or Envoy first. | Reimplements things a mature gateway gets for free: admin API, plugin ecosystem, battle-tested edge cases in header handling and connection pooling. |
| Fixed-window Redis counter, not a real token bucket | The task specified an atomic `INCR` + `EXPIRE` Lua script — that's a fixed-window counter, not a token bucket (a token bucket needs continuous refill math, a different script). Implemented literally as specified. | Up to 2x capacity can pass across a window boundary (e.g. 100 requests just before the window resets, 100 more just after). Acceptable for a demo; a real budget would want a sliding window or true token bucket. |
| 4 microservices, not a modular monolith | Independent failure isolation (this gateway degrading doesn't take `ledger-core`'s posting path down) and independent deploy cadence — `ledger-recon`'s reconciliation logic changes on a different rhythm than the gateway's rate-limit tuning. | Real coordination cost: four repos, four CI pipelines, four sets of dependency upgrades, and a network hop (with all its failure modes) where a modular monolith would have a function call. **A monolith wins here** if the team is small and the services don't actually scale or fail independently in practice — the boundaries in this repo were drawn to demonstrate gateway patterns, not because the traffic volume demands it. |
| Kafka, not RabbitMQ, for the event stream | `ledger-core`'s posted-transaction events are a log to be replayed — `ledger-recon` needs to reconstruct reconciliation state from history, possibly re-consuming from an earlier offset after a bug fix. That's retention and replay, which is what a log-structured broker is for. | RabbitMQ's routing (exchanges, per-consumer queues, priority) is more expressive for transient task distribution — irrelevant here since there's exactly one durable stream, not a work queue. |
| `resilience4j-reactor` operators wired by hand, not `resilience4j-spring-boot3`'s autoconfiguration | That module's actuator/AOP integration targets Spring Boot 3's actuator API. Spring Boot 4 changed enough there that trusting its autoconfiguration to load cleanly wasn't a safe bet; explicit registries in `ResilienceConfig` sidestep the question entirely and are easy to unit-test. | No `@CircuitBreaker`/`@Retry` annotations — the two downstream routes are few enough that explicit wiring in `DownstreamResilienceDecorator` isn't a real cost. |
| Gateway forwards bodies byte-for-byte | The gateway never models ledger-core's or ledger-query's DTOs. A second copy of those types here is one more place for the two services to drift out of sync. | No request/response validation at the gateway layer — a malformed body reaches the downstream service before it's rejected, which is fine since that service validates it anyway. |

---

## Observability

- `GET /actuator/health` — liveness and readiness probes enabled.
- `GET /actuator/prometheus` — Micrometer metrics, including:
  - `resilience4j_circuitbreaker_state{name="core"|"query",state=...}` — one gauge per
    state (`closed`, `open`, `half_open`, ...), `1.0` on whichever is current.
  - `resilience4j_retry_calls_total` — retry outcomes by kind (`successful_without_retry`,
    `successful_with_retry`, `failed_with_retry`, ...).
  - `gateway_rate_limit_rejected_total` — count of `429` responses, tagged by
    application only (never by subject — that would be an unbounded cardinality label
    on a per-user value).
- Logs are structured JSON on stdout via the Logstash encoder. Every log line inside a
  request carries `request_id`; rate-limit rejections and security failures also carry
  `subject`. `X-Request-Id` is assigned before any other filter runs and echoed back on
  the response, so it correlates a client-visible header with the log line that
  explains a 401/403/429/503.

---

## Testing

```bash
./gradlew test
```

| Layer | Tooling | What it proves |
|---|---|---|
| Unit | JUnit 5 + MockK | Rate limiter logic against a mocked Redis template, routing decisions via mocked handlers, downstream-error-to-HTTP-status mapping, the 429 path with a mocked `RateLimiter` |
| Integration | Testcontainers (Redis) | `RateLimitIT`: two independent connections share one counter per subject; exactly `capacity` requests are allowed out of a larger burst |
| Integration | WireMock | `ResilienceIT`: a failing call retries and succeeds once the downstream recovers, backoff actually delays the next attempt, and the circuit opens after the failure threshold and stops reaching WireMock at all |

All of the above ran against real infrastructure at least once while building this
repo — not just as automated tests, but as a live `docker compose up` exercising
scope enforcement, rate limiting and circuit-breaker recovery end to end.

---

## API

| Route | Required scope | Downstream |
|---|---|---|
| `POST /v1/transactions` | `SCOPE_ledger:write` | `ledger-core` |
| `GET /v1/accounts/{id}/balance` | `SCOPE_ledger:read` | `ledger-query` |

| Status | Meaning |
|---|---|
| `2xx` / other `4xx`/`5xx` | Relayed from the downstream service unchanged |
| `401` | No token, or the token failed JWT validation |
| `403` | Valid token, missing the required scope |
| `429` | Rate limit exceeded; `Retry-After` header set |
| `503` | Downstream unreachable, or its circuit breaker is open |
| `504` | Downstream call timed out |

Gateway-owned error responses are RFC 9457 problem details with a `type` URN stable
per failure mode (`urn:problem-type:ledger-gateway:...`).

# CLAUDE.md

Guidance for AI coding assistants working in this repository.

## Attribution

- Do **not** add `Co-Authored-By:` trailers, `Generated with Claude Code` footers, or
  any reference to an AI assistant in commit messages, PR descriptions, code comments
  or documentation.
- Authorship of this repository belongs solely to its owner.

## Scope

`ledger-gateway` is the API gateway in front of the ledger system. Its single
responsibility is edge concerns for the two write/read services: authentication,
per-subject rate limiting, routing, and resilience against downstream failure.

Out of scope: anything that requires understanding a ledger transaction or balance.
The gateway forwards request/response bodies byte-for-byte — it does not parse,
validate or model ledger-core's or ledger-query's DTOs. Owning a second copy of those
types here would just be one more place for the two services to drift.

## Commands

```bash
./gradlew build                       # compile + unit tests
./gradlew test                        # all tests (integration tests need Docker)
./gradlew test --tests '*Test'        # unit tests only
./gradlew test --tests '*IT'          # integration tests only
./gradlew bootRun

docker compose up -d redis keycloak core-stub query-stub   # dependencies only
docker compose up --build                                  # full stack
docker build -t ledger-gateway:local .
```

## Architecture rules

Structured by feature, not by technical layer:

```
security/     OAuth2 resource server config, JWT scope enforcement
ratelimit/    Redis-backed rate limiter + the WebFilter that enforces it
routing/      WebClient beans, route handlers, downstream error mapping
resilience/   circuit breaker / retry / timeout registries and the operator that
              composes them around a downstream call
web/          cross-cutting: request correlation, problem details, MDC logging
config/       typed configuration properties
```

- Reactive end to end (WebFlux + Reactor). This is the one ledger service where that's
  actually justified: a gateway is I/O-bound fan-out to downstream services, not
  something holding a database row lock for the duration of a transaction. Contrast
  with `ledger-core`, which uses platform threads because Loom gives it scalability
  without rewriting `JdbcClient` transactions onto R2DBC.
- Every downstream call goes through `DownstreamResilienceDecorator`. A `WebClient`
  call built outside it has no timeout, no circuit breaker and no retry — exactly the
  failure modes a gateway exists to contain.
- Constructor injection only. No field injection, no `@Autowired` on properties.
- `val` and `data class` by default.

## Code style

- No `!!`. If a value can be null, model it.
- Structured logging via `log.atInfo().addKeyValue(...)`, never string-interpolated
  values — they become ungreppable in JSON output. Every log call that needs
  `request_id`/`subject` goes through `LoggingContext.withContext { ... }`: WebFlux
  does not propagate ThreadLocal state across reactive stages, so raw `MDC.put` calls
  are only trustworthy inside that explicit, synchronous scope.
- Downstream errors are mapped once, in `DownstreamErrorMapper`. A downstream's own
  4xx/5xx response (status + body) passes through unchanged; only gateway-level
  failures — an open circuit, a timeout, an unreachable host — get a gateway-owned
  RFC 9457 problem detail, because there is no downstream response to relay.

## Testing rules

- Unit tests (`*Test`): no Spring context, MockK for Redis/collaborators.
- Integration tests (`*IT`): real infrastructure, no mocks of the thing under test.
  `RateLimitIT` uses real Redis via Testcontainers; `ResilienceIT` uses a real WireMock
  server. Neither needs a Spring context — `RedisRateLimiter` and
  `DownstreamResilienceDecorator` are plain classes.
- A change to rate-limit key derivation, the Lua script, or resilience composition
  order requires a test that would fail without it.
- Test names are full sentences describing behaviour, not method names.

## Non-negotiable invariants

1. Rate limiting is keyed by JWT subject, never by IP alone, and runs after
   authentication — `RateLimitWebFilter` relies on Spring Security's filter chain
   (order -100) having already populated the principal.
2. Retry must ignore `CallNotPermittedException`. Retrying while the circuit is open
   burns another call against a downstream that's already known to be unhealthy.
3. Resilience composition order is timeout (innermost) → circuit breaker → retry
   (outermost). Reversing retry and circuit breaker lets retries bypass the breaker's
   call accounting.
4. `X-Request-Id` is assigned by the first filter that runs (before security, before
   rate limiting) and is present on every downstream call and every log line —
   including 401s and 429s, which is exactly when a correlation id matters most.
5. `circuitBreakerConfig` always sets `minimumNumberOfCalls` alongside
   `slidingWindowSize`. resilience4j defaults the former to 100 independently of the
   latter, so a small window silently never opens without this.
6. Actuator endpoints are `permitAll` at the application layer. That's a deliberate
   bet that the network boundary (compose/orchestrator) keeps them unreachable from
   JWT-bearing clients — not a claim that scraping is inherently safe to leave
   unauthenticated. Don't remove the network isolation without adding an app-level
   check here first.

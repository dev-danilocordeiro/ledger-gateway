package dev.danilocordeiro.gateway.ratelimit

import dev.danilocordeiro.gateway.web.LoggingContext
import dev.danilocordeiro.gateway.web.ProblemDetailWriter
import dev.danilocordeiro.gateway.web.ProblemTypes
import dev.danilocordeiro.gateway.web.problemDetail
import dev.danilocordeiro.gateway.web.requestId
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

private const val ACTUATOR_PREFIX = "/actuator"

/**
 * Registered as a plain WebFilter bean, which Spring Boot orders around the security
 * filter chain (a single WebFilter itself, at order -100). @Order(0) here means: after
 * authentication has run and populated the JWT principal, before the route handler.
 */
@Component
@Order(0)
class RateLimitWebFilter(
    private val rateLimiter: RateLimiter,
    private val problemDetailWriter: ProblemDetailWriter,
    meterRegistry: MeterRegistry,
) : WebFilter {

    private val log = LoggerFactory.getLogger(javaClass)
    private val rejectedCounter = meterRegistry.counter("gateway_rate_limit_rejected_total")

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        if (exchange.request.path.value().startsWith(ACTUATOR_PREFIX)) {
            return chain.filter(exchange)
        }

        return subjectOf(exchange).flatMap { subject ->
            rateLimiter.tryAcquire(subject).flatMap { decision ->
                if (decision.allowed) {
                    exchange.response.headers.set("X-RateLimit-Remaining", decision.remaining.toString())
                    chain.filter(exchange)
                } else {
                    reject(exchange, subject, decision)
                }
            }
        }
    }

    private fun subjectOf(exchange: ServerWebExchange): Mono<String> =
        exchange.getPrincipal<JwtAuthenticationToken>()
            .map { token -> token.token.subject ?: "anonymous" }
            .defaultIfEmpty("anonymous")

    private fun reject(exchange: ServerWebExchange, subject: String, decision: RateLimitDecision): Mono<Void> {
        rejectedCounter.increment()
        val requestId = exchange.requestId()
        LoggingContext.withContext(requestId, subject) {
            log.atWarn()
                .addKeyValue("retry_after_seconds", decision.retryAfterSeconds)
                .log("Rate limit exceeded")
        }
        exchange.response.headers.set("Retry-After", decision.retryAfterSeconds.toString())
        val problem = problemDetail(
            status = HttpStatus.TOO_MANY_REQUESTS,
            type = ProblemTypes.RATE_LIMITED,
            title = "Too Many Requests",
            detail = "Rate limit exceeded, retry after ${decision.retryAfterSeconds}s.",
            requestId = requestId,
        )
        return problemDetailWriter.write(exchange.response, HttpStatus.TOO_MANY_REQUESTS, problem)
    }
}

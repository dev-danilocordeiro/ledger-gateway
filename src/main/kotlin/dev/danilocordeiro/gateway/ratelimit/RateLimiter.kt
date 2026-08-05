package dev.danilocordeiro.gateway.ratelimit

import reactor.core.publisher.Mono

data class RateLimitDecision(
    val allowed: Boolean,
    val remaining: Long,
    val retryAfterSeconds: Long,
)

/**
 * A rate limiter keyed by an arbitrary string (the JWT subject, here). Kept as an
 * interface so the WebFilter that consumes it can be unit-tested with a fake, without
 * pulling Redis into that test.
 */
interface RateLimiter {
    fun tryAcquire(key: String): Mono<RateLimitDecision>
}

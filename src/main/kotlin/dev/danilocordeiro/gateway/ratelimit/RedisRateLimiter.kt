package dev.danilocordeiro.gateway.ratelimit

import dev.danilocordeiro.gateway.config.GatewayProperties
import org.springframework.core.io.ClassPathResource
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

/**
 * Counters live in Redis so every gateway replica shares the same budget per subject.
 *
 * Algorithm note: this is a fixed-window counter (INCR + EXPIRE), not a leaky/true
 * token bucket — a real token bucket needs continuous refill math (elapsed time *
 * rate), which is a different Lua script than the one specified for this project
 * (atomic INCR + EXPIRE). Implemented literally as specified; a fixed window can let
 * up to 2x capacity through across a window boundary, which is an acceptable
 * trade-off for a demo gateway but worth knowing if this becomes a real budget.
 */
@Component
class RedisRateLimiter(
    private val redisTemplate: ReactiveStringRedisTemplate,
    private val properties: GatewayProperties,
) : RateLimiter {

    @Suppress("UNCHECKED_CAST")
    private val script: RedisScript<List<Long>> =
        RedisScript.of(ClassPathResource("lua/rate-limiter.lua"), List::class.java) as RedisScript<List<Long>>

    override fun tryAcquire(key: String): Mono<RateLimitDecision> {
        val capacity = properties.rateLimit.capacity
        val window = properties.rateLimit.windowSeconds
        val redisKey = "ratelimit:$key"

        return redisTemplate
            .execute(script, listOf(redisKey), listOf(window.toString(), capacity.toString()))
            .next()
            .map { result ->
                RateLimitDecision(
                    allowed = result[0] == 1L,
                    remaining = result[1],
                    retryAfterSeconds = result[2],
                )
            }
    }
}

package dev.danilocordeiro.gateway.ratelimit

import dev.danilocordeiro.gateway.config.GatewayProperties
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import reactor.core.publisher.Flux
import kotlin.test.Test
import kotlin.test.assertEquals

class RedisRateLimiterTest {

    private val redisTemplate = mockk<ReactiveStringRedisTemplate>()
    private val properties = GatewayProperties(
        rateLimit = GatewayProperties.RateLimit(capacity = 10, windowSeconds = 60),
    )
    private val rateLimiter = RedisRateLimiter(redisTemplate, properties)

    @Test
    fun `allows the request and reports remaining budget when the script allows it`() {
        every {
            redisTemplate.execute<List<Long>>(any<RedisScript<List<Long>>>(), any(), any())
        } returns Flux.just(listOf(1L, 5L, 60L))

        val decision = rateLimiter.tryAcquire("user-1").block()!!

        assertEquals(true, decision.allowed)
        assertEquals(5L, decision.remaining)
        assertEquals(60L, decision.retryAfterSeconds)
    }

    @Test
    fun `rejects the request once the script reports the window is exhausted`() {
        every {
            redisTemplate.execute<List<Long>>(any<RedisScript<List<Long>>>(), any(), any())
        } returns Flux.just(listOf(0L, 0L, 12L))

        val decision = rateLimiter.tryAcquire("user-1").block()!!

        assertEquals(false, decision.allowed)
        assertEquals(0L, decision.remaining)
        assertEquals(12L, decision.retryAfterSeconds)
    }

    @Test
    fun `keys the counter by subject and passes capacity and window as script args`() {
        val keysSlot = slot<List<String>>()
        val argsSlot = slot<List<String>>()
        every {
            redisTemplate.execute<List<Long>>(any<RedisScript<List<Long>>>(), capture(keysSlot), capture(argsSlot))
        } returns Flux.just(listOf(1L, 9L, 60L))

        rateLimiter.tryAcquire("user-42").block()

        assertEquals(listOf("ratelimit:user-42"), keysSlot.captured)
        assertEquals(listOf("60", "10"), argsSlot.captured)
    }
}

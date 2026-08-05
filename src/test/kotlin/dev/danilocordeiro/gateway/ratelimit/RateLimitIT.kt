package dev.danilocordeiro.gateway.ratelimit

import dev.danilocordeiro.gateway.config.GatewayProperties
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import reactor.core.publisher.Flux
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Real Redis via Testcontainers, proving the counter is shared correctly across two
 * independent connections (standing in for two gateway replicas), not just correct
 * within a single process.
 */
@Testcontainers
class RateLimitIT {

    companion object {
        @Container
        @JvmField
        val redis: GenericContainer<*> = GenericContainer(DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379)
    }

    private lateinit var factoryA: LettuceConnectionFactory
    private lateinit var factoryB: LettuceConnectionFactory

    @BeforeEach
    fun setUp() {
        factoryA = newConnectionFactory()
        factoryB = newConnectionFactory()
    }

    @AfterEach
    fun tearDown() {
        factoryA.destroy()
        factoryB.destroy()
    }

    private fun newConnectionFactory(): LettuceConnectionFactory =
        LettuceConnectionFactory(RedisStandaloneConfiguration(redis.host, redis.getMappedPort(6379)))
            .apply { afterPropertiesSet() }

    private fun rateLimiter(factory: LettuceConnectionFactory, capacity: Long): RedisRateLimiter =
        RedisRateLimiter(
            ReactiveStringRedisTemplate(factory),
            GatewayProperties(rateLimit = GatewayProperties.RateLimit(capacity = capacity, windowSeconds = 60)),
        )

    @Test
    fun `two gateway replicas sharing Redis enforce one combined budget per subject`() {
        val subject = "user-${UUID.randomUUID()}"
        val replicaA = rateLimiter(factoryA, capacity = 10)
        val replicaB = rateLimiter(factoryB, capacity = 10)

        val decisionsFromA = Flux.range(1, 6).flatMap { replicaA.tryAcquire(subject) }.collectList().block()!!
        val decisionsFromB = Flux.range(1, 6).flatMap { replicaB.tryAcquire(subject) }.collectList().block()!!

        val totalAllowed = (decisionsFromA + decisionsFromB).count { it.allowed }
        assertEquals(10, totalAllowed, "12 requests were made against a shared budget of 10")
    }

    @Test
    fun `exactly the requests within capacity are allowed and the rest are rejected`() {
        val subject = "user-${UUID.randomUUID()}"
        val limiter = rateLimiter(factoryA, capacity = 5)

        val decisions = (1..12).map { limiter.tryAcquire(subject).block()!! }

        assertEquals(5, decisions.count { it.allowed })
        assertEquals(7, decisions.count { !it.allowed })
    }
}

package dev.danilocordeiro.gateway.ratelimit

import dev.danilocordeiro.gateway.web.CorrelationIdWebFilter
import dev.danilocordeiro.gateway.web.ProblemDetailWriter
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.every
import io.mockk.mockk
import org.springframework.http.HttpStatus
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.web.reactive.function.server.ServerResponse
import org.springframework.web.reactive.function.server.router
import reactor.core.publisher.Mono
import tools.jackson.databind.json.JsonMapper
import kotlin.test.Test
import kotlin.test.assertEquals

class RateLimitWebFilterTest {

    private val rateLimiter = mockk<RateLimiter>()
    private val problemDetailWriter = ProblemDetailWriter(JsonMapper.builder().build())
    private val filter = RateLimitWebFilter(rateLimiter, problemDetailWriter, SimpleMeterRegistry())

    private val client: WebTestClient = WebTestClient.bindToRouterFunction(
        router { GET("/v1/ping") { ServerResponse.ok().build() } },
    ).webFilter<WebTestClient.RouterFunctionSpec>(CorrelationIdWebFilter(), filter).build()

    @Test
    fun `passes the request through and reports remaining budget when allowed`() {
        every { rateLimiter.tryAcquire(any()) } returns Mono.just(RateLimitDecision(true, 4, 60))

        client.get().uri("/v1/ping")
            .exchange()
            .expectStatus().isOk
            .expectHeader().valueEquals("X-RateLimit-Remaining", "4")
    }

    @Test
    fun `returns 429 with Retry-After once the limit is exceeded`() {
        every { rateLimiter.tryAcquire(any()) } returns Mono.just(RateLimitDecision(false, 0, 37))

        client.get().uri("/v1/ping")
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
            .expectHeader().valueEquals("Retry-After", "37")
    }

    @Test
    fun `dispatches requests past the configured limit and counts exactly the rejected ones`() {
        var callCount = 0
        every { rateLimiter.tryAcquire(any()) } answers {
            callCount++
            if (callCount <= 5) Mono.just(RateLimitDecision(true, (5 - callCount).toLong(), 60))
            else Mono.just(RateLimitDecision(false, 0, 60))
        }

        val statuses = (1..8).map {
            client.get().uri("/v1/ping").exchange().returnResult(String::class.java).status
        }

        assertEquals(5, statuses.count { it == HttpStatus.OK })
        assertEquals(3, statuses.count { it == HttpStatus.TOO_MANY_REQUESTS })
    }
}

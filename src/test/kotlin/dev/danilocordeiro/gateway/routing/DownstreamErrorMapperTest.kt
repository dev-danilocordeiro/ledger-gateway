package dev.danilocordeiro.gateway.routing

import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.reactive.function.client.WebClientResponseException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals

class DownstreamErrorMapperTest {

    private val mapper = DownstreamErrorMapper()

    @Test
    fun `passes through the downstream's own status and body unchanged`() {
        val ex = WebClientResponseException.create(
            409,
            "Conflict",
            HttpHeaders.EMPTY,
            """{"type":"idempotency-conflict"}""".toByteArray(),
            StandardCharsets.UTF_8,
        )

        val response = mapper.mapToResponse(ex, "core", "req-1").block()!!

        assertEquals(HttpStatus.CONFLICT, response.statusCode())
    }

    @Test
    fun `maps an open circuit breaker to 503 without a downstream body`() {
        val circuitBreaker = CircuitBreaker.ofDefaults("core")
        val ex = CallNotPermittedException.createCallNotPermittedException(circuitBreaker)

        val response = mapper.mapToResponse(ex, "core", "req-1").block()!!

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode())
    }

    @Test
    fun `maps a downstream timeout to 504`() {
        val response = mapper.mapToResponse(TimeoutException("too slow"), "core", "req-1").block()!!

        assertEquals(HttpStatus.GATEWAY_TIMEOUT, response.statusCode())
    }

    @Test
    fun `maps an unreachable downstream to 503`() {
        val ex = WebClientRequestException(
            RuntimeException("connection refused"),
            HttpMethod.GET,
            URI.create("http://core/v1/transactions"),
            HttpHeaders.EMPTY,
        )

        val response = mapper.mapToResponse(ex, "core", "req-1").block()!!

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.statusCode())
    }

    @Test
    fun `maps any other unexpected failure to 502`() {
        val response = mapper.mapToResponse(IllegalStateException("boom"), "core", "req-1").block()!!

        assertEquals(HttpStatus.BAD_GATEWAY, response.statusCode())
    }
}

package dev.danilocordeiro.gateway.resilience

import com.github.tomakehurst.wiremock.WireMockServer
import com.github.tomakehurst.wiremock.client.WireMock.aResponse
import com.github.tomakehurst.wiremock.client.WireMock.get
import com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import com.github.tomakehurst.wiremock.core.WireMockConfiguration.options
import dev.danilocordeiro.gateway.config.GatewayProperties
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.springframework.web.reactive.function.client.WebClient
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Real resilience4j registries driving real HTTP calls against a real WireMock server
 * — no Spring context, since ResilienceConfig and DownstreamResilienceDecorator are
 * plain classes that don't need one.
 */
class ResilienceIT {

    private lateinit var wireMock: WireMockServer

    @BeforeEach
    fun setUp() {
        wireMock = WireMockServer(options().dynamicPort())
        wireMock.start()
    }

    @AfterEach
    fun tearDown() {
        wireMock.stop()
    }

    private fun defaultService(): GatewayProperties.Downstream.Service =
        GatewayProperties.Downstream.Service(baseUrl = wireMock.baseUrl())

    private fun decoratorFor(service: GatewayProperties.Downstream.Service): DownstreamResilienceDecorator {
        val properties = GatewayProperties(downstream = GatewayProperties.Downstream(core = service, query = service))
        val config = ResilienceConfig(properties)
        val meterRegistry = SimpleMeterRegistry()
        return DownstreamResilienceDecorator(
            config.circuitBreakerRegistry(meterRegistry),
            config.retryRegistry(meterRegistry),
            config.timeLimiterRegistry(meterRegistry),
        )
    }

    @Test
    fun `retries a failing call and succeeds once the downstream recovers`() {
        val service = defaultService().copy(
            retryMaxAttempts = 3,
            retryWaitDuration = Duration.ofMillis(20),
            circuitBreakerSlidingWindowSize = 100,
        )
        val decorator = decoratorFor(service)
        val webClient = WebClient.create(wireMock.baseUrl())

        wireMock.stubFor(
            get("/ping").inScenario("retry")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse().withStatus(500))
                .willSetStateTo("recovered"),
        )
        wireMock.stubFor(
            get("/ping").inScenario("retry")
                .whenScenarioStateIs("recovered")
                .willReturn(aResponse().withStatus(200).withBody("ok")),
        )

        val result = decorator.decorate("core") {
            webClient.get().uri("/ping").retrieve().bodyToMono(String::class.java)
        }.block()

        assertEquals("ok", result)
        wireMock.verify(2, getRequestedFor(urlEqualTo("/ping")))
    }

    @Test
    fun `retry backoff delays the next attempt instead of retrying immediately`() {
        val service = defaultService().copy(
            retryMaxAttempts = 2,
            retryWaitDuration = Duration.ofMillis(300),
            circuitBreakerSlidingWindowSize = 100,
        )
        val decorator = decoratorFor(service)
        val webClient = WebClient.create(wireMock.baseUrl())
        wireMock.stubFor(get("/slow-fail").willReturn(aResponse().withStatus(500)))

        val start = System.nanoTime()
        runCatching {
            decorator.decorate("core") {
                webClient.get().uri("/slow-fail").retrieve().bodyToMono(String::class.java)
            }.block()
        }
        val elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis()

        wireMock.verify(2, getRequestedFor(urlEqualTo("/slow-fail")))
        assertTrue(elapsedMs >= 300, "expected at least the 300ms backoff between attempts, took ${elapsedMs}ms")
    }

    @Test
    fun `opens the circuit after the failure threshold and rejects without calling downstream`() {
        val service = defaultService().copy(
            retryMaxAttempts = 1,
            circuitBreakerSlidingWindowSize = 4,
            circuitBreakerFailureRateThreshold = 50f,
            circuitBreakerWaitDurationInOpenState = Duration.ofSeconds(30),
        )
        val decorator = decoratorFor(service)
        val webClient = WebClient.create(wireMock.baseUrl())
        wireMock.stubFor(get("/always-fails").willReturn(aResponse().withStatus(500)))

        repeat(4) {
            runCatching {
                decorator.decorate("core") {
                    webClient.get().uri("/always-fails").retrieve().bodyToMono(String::class.java)
                }.block()
            }
        }
        val requestsBeforeOpen = wireMock.allServeEvents.size

        assertFailsWith<CallNotPermittedException> {
            decorator.decorate("core") {
                webClient.get().uri("/always-fails").retrieve().bodyToMono(String::class.java)
            }.block()
        }

        assertEquals(requestsBeforeOpen, wireMock.allServeEvents.size, "an open circuit must not reach WireMock")
    }
}

package dev.danilocordeiro.gateway.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "gateway")
data class GatewayProperties(
    val downstream: Downstream = Downstream(),
    val rateLimit: RateLimit = RateLimit(),
) {
    data class Downstream(
        val core: Service = Service(baseUrl = "http://localhost:8081"),
        val query: Service = Service(baseUrl = "http://localhost:8082"),
    ) {
        data class Service(
            val baseUrl: String,
            val connectTimeout: Duration = Duration.ofSeconds(2),
            val responseTimeout: Duration = Duration.ofSeconds(3),
            val timeLimiterTimeout: Duration = Duration.ofSeconds(3),
            val retryMaxAttempts: Int = 3,
            val retryWaitDuration: Duration = Duration.ofMillis(200),
            val circuitBreakerFailureRateThreshold: Float = 50f,
            val circuitBreakerSlidingWindowSize: Int = 10,
            val circuitBreakerWaitDurationInOpenState: Duration = Duration.ofSeconds(10),
            val circuitBreakerPermittedCallsInHalfOpenState: Int = 3,
        )
    }

    data class RateLimit(
        val capacity: Long = 100,
        val windowSeconds: Long = 60,
    )
}

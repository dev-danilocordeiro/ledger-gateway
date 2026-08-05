package dev.danilocordeiro.gateway.resilience

import dev.danilocordeiro.gateway.config.GatewayProperties
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.core.IntervalFunction
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics
import io.github.resilience4j.micrometer.tagged.TaggedTimeLimiterMetrics
import io.github.resilience4j.retry.RetryConfig
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.timelimiter.TimeLimiterConfig
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Registries are built by hand rather than via resilience4j-spring-boot3's
 * autoconfiguration: that module's Spring Boot 3 actuator/AOP integration is not
 * guaranteed to load cleanly under Spring Boot 4's actuator API, and the app doesn't
 * need its @CircuitBreaker/@Retry annotation support — the two downstream routes are
 * few enough to wire explicitly. The plain resilience4j-reactor operators used by
 * DownstreamResilienceDecorator are unaffected by that autoconfiguration either way.
 */
@Configuration
class ResilienceConfig(private val properties: GatewayProperties) {

    @Bean
    fun circuitBreakerRegistry(meterRegistry: MeterRegistry): CircuitBreakerRegistry {
        val registry = CircuitBreakerRegistry.ofDefaults()
        registry.circuitBreaker("core", circuitBreakerConfig(properties.downstream.core))
        registry.circuitBreaker("query", circuitBreakerConfig(properties.downstream.query))
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(registry).bindTo(meterRegistry)
        return registry
    }

    @Bean
    fun retryRegistry(meterRegistry: MeterRegistry): RetryRegistry {
        val registry = RetryRegistry.ofDefaults()
        registry.retry("core", retryConfig(properties.downstream.core))
        registry.retry("query", retryConfig(properties.downstream.query))
        TaggedRetryMetrics.ofRetryRegistry(registry).bindTo(meterRegistry)
        return registry
    }

    @Bean
    fun timeLimiterRegistry(meterRegistry: MeterRegistry): TimeLimiterRegistry {
        val registry = TimeLimiterRegistry.ofDefaults()
        registry.timeLimiter("core", timeLimiterConfig(properties.downstream.core))
        registry.timeLimiter("query", timeLimiterConfig(properties.downstream.query))
        TaggedTimeLimiterMetrics.ofTimeLimiterRegistry(registry).bindTo(meterRegistry)
        return registry
    }

    private fun circuitBreakerConfig(service: GatewayProperties.Downstream.Service): CircuitBreakerConfig =
        CircuitBreakerConfig.custom()
            .failureRateThreshold(service.circuitBreakerFailureRateThreshold)
            .slidingWindowSize(service.circuitBreakerSlidingWindowSize)
            // resilience4j defaults minimumNumberOfCalls to 100 independently of the
            // sliding window size, so without this the failure rate is never
            // evaluated until 100 calls have happened, no matter how small the
            // window is configured to be.
            .minimumNumberOfCalls(service.circuitBreakerSlidingWindowSize)
            .waitDurationInOpenState(service.circuitBreakerWaitDurationInOpenState)
            .permittedNumberOfCallsInHalfOpenState(service.circuitBreakerPermittedCallsInHalfOpenState)
            .build()

    private fun retryConfig(service: GatewayProperties.Downstream.Service): RetryConfig =
        RetryConfig.custom<Any>()
            .maxAttempts(service.retryMaxAttempts)
            .intervalFunction(IntervalFunction.ofExponentialBackoff(service.retryWaitDuration))
            // Retrying while the breaker is open just burns another call budget for
            // nothing — the breaker already knows the downstream is unhealthy.
            .ignoreExceptions(CallNotPermittedException::class.java)
            .build()

    private fun timeLimiterConfig(service: GatewayProperties.Downstream.Service): TimeLimiterConfig =
        TimeLimiterConfig.custom()
            .timeoutDuration(service.timeLimiterTimeout)
            .build()
}

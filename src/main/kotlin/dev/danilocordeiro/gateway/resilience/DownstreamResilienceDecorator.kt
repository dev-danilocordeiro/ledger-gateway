package dev.danilocordeiro.gateway.resilience

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator
import io.github.resilience4j.reactor.retry.RetryOperator
import io.github.resilience4j.reactor.timelimiter.TimeLimiterOperator
import io.github.resilience4j.retry.RetryRegistry
import io.github.resilience4j.timelimiter.TimeLimiterRegistry
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

/**
 * Composition order matters: the time limiter (innermost) bounds a single attempt,
 * the circuit breaker (middle) records each attempt's outcome including timeouts, and
 * retry (outermost) re-issues the whole timed-and-breaker-guarded call. Reversing
 * retry and circuit-breaker would let retries bypass the breaker's call accounting.
 */
@Component
class DownstreamResilienceDecorator(
    private val circuitBreakerRegistry: CircuitBreakerRegistry,
    private val retryRegistry: RetryRegistry,
    private val timeLimiterRegistry: TimeLimiterRegistry,
) {

    fun <T : Any> decorate(service: String, call: () -> Mono<T>): Mono<T> {
        val circuitBreaker = circuitBreakerRegistry.circuitBreaker(service)
        val retry = retryRegistry.retry(service)
        val timeLimiter = timeLimiterRegistry.timeLimiter(service)

        return call()
            .transformDeferred(TimeLimiterOperator.of(timeLimiter))
            .transformDeferred(CircuitBreakerOperator.of(circuitBreaker))
            .transformDeferred(RetryOperator.of(retry))
    }
}

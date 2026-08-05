package dev.danilocordeiro.gateway.routing

import dev.danilocordeiro.gateway.web.LoggingContext
import dev.danilocordeiro.gateway.web.ProblemTypes
import dev.danilocordeiro.gateway.web.problemDetail
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClientRequestException
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.reactive.function.server.ServerResponse
import reactor.core.publisher.Mono
import java.util.concurrent.TimeoutException

/**
 * Downstream failures fall into two families: the downstream answered with an error
 * (its status and RFC 9457 body are passed through unchanged, since ledger-core and
 * ledger-query already speak problem+json), or the gateway itself gave up on the
 * downstream (timeout, open circuit, connection failure) — those get a gateway-owned
 * problem detail, since there is no downstream response to relay.
 */
@Component
class DownstreamErrorMapper {

    private val log = LoggerFactory.getLogger(javaClass)

    fun mapToResponse(ex: Throwable, service: String, requestId: String): Mono<ServerResponse> =
        LoggingContext.withContext(requestId) {
            when (ex) {
                is WebClientResponseException -> passThrough(ex)

                is CallNotPermittedException -> {
                    log.atWarn()
                        .addKeyValue("service", service)
                        .log("Circuit breaker open, rejecting without calling downstream")
                    gatewayProblem(
                        status = HttpStatus.SERVICE_UNAVAILABLE,
                        type = ProblemTypes.CIRCUIT_OPEN,
                        title = "Service Unavailable",
                        detail = "Downstream service '$service' is temporarily unavailable (circuit open).",
                        requestId = requestId,
                    )
                }

                is TimeoutException -> {
                    log.atWarn()
                        .addKeyValue("service", service)
                        .log("Downstream call timed out")
                    gatewayProblem(
                        status = HttpStatus.GATEWAY_TIMEOUT,
                        type = ProblemTypes.DOWNSTREAM_TIMEOUT,
                        title = "Gateway Timeout",
                        detail = "Downstream service '$service' did not respond in time.",
                        requestId = requestId,
                    )
                }

                is WebClientRequestException -> {
                    log.atError()
                        .addKeyValue("service", service)
                        .addKeyValue("error", ex.message)
                        .log("Failed to reach downstream service")
                    gatewayProblem(
                        status = HttpStatus.SERVICE_UNAVAILABLE,
                        type = ProblemTypes.DOWNSTREAM_UNAVAILABLE,
                        title = "Service Unavailable",
                        detail = "Downstream service '$service' could not be reached.",
                        requestId = requestId,
                    )
                }

                else -> {
                    log.atError()
                        .addKeyValue("service", service)
                        .addKeyValue("error", ex.message)
                        .log("Unexpected error calling downstream service")
                    gatewayProblem(
                        status = HttpStatus.BAD_GATEWAY,
                        type = ProblemTypes.DOWNSTREAM_ERROR,
                        title = "Bad Gateway",
                        detail = "Unexpected error calling downstream service '$service'.",
                        requestId = requestId,
                    )
                }
            }
        }

    private fun passThrough(ex: WebClientResponseException): Mono<ServerResponse> {
        val contentType = ex.headers.contentType ?: MediaType.APPLICATION_JSON
        return ServerResponse.status(ex.statusCode)
            .contentType(contentType)
            .bodyValue(ex.responseBodyAsString)
    }

    private fun gatewayProblem(
        status: HttpStatus,
        type: java.net.URI,
        title: String,
        detail: String,
        requestId: String,
    ): Mono<ServerResponse> {
        val problem = problemDetail(status, type, title, detail, requestId)
        return ServerResponse.status(status)
            .headers { it.set(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE) }
            .bodyValue(problem)
    }
}

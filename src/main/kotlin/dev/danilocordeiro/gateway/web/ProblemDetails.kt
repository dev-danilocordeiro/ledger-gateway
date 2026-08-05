package dev.danilocordeiro.gateway.web

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.http.server.reactive.ServerHttpResponse
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import tools.jackson.databind.ObjectMapper
import java.net.URI

/**
 * Problem types are URNs, not resolvable URLs: nothing dereferences them, they are
 * stable identifiers for RFC 9457 `type` per RFC 3986's urn: scheme.
 */
object ProblemTypes {
    private const val BASE = "urn:problem-type:ledger-gateway"
    val RATE_LIMITED: URI = URI.create("$BASE:rate-limited")
    val CIRCUIT_OPEN: URI = URI.create("$BASE:circuit-breaker-open")
    val DOWNSTREAM_TIMEOUT: URI = URI.create("$BASE:downstream-timeout")
    val DOWNSTREAM_UNAVAILABLE: URI = URI.create("$BASE:downstream-unavailable")
    val DOWNSTREAM_ERROR: URI = URI.create("$BASE:downstream-error")
    val UNAUTHENTICATED: URI = URI.create("$BASE:unauthenticated")
    val FORBIDDEN: URI = URI.create("$BASE:forbidden")
}

fun problemDetail(
    status: HttpStatus,
    type: URI,
    title: String,
    detail: String,
    requestId: String,
): ProblemDetail {
    val problem = ProblemDetail.forStatusAndDetail(status, detail)
    problem.type = type
    problem.title = title
    problem.setProperty("requestId", requestId)
    return problem
}

/**
 * Writes a ProblemDetail directly to a ServerHttpResponse. Needed in the two places
 * that run outside a RouterFunction handler and so cannot return a Mono<ServerResponse>:
 * the rate-limit WebFilter and the OAuth2 entry point / access-denied handler.
 */
@Component
class ProblemDetailWriter(private val objectMapper: ObjectMapper) {

    fun write(response: ServerHttpResponse, status: HttpStatus, problem: ProblemDetail): Mono<Void> {
        response.statusCode = status
        response.headers.contentType = MediaType.APPLICATION_PROBLEM_JSON
        val bytes = objectMapper.writeValueAsBytes(problem)
        val buffer = response.bufferFactory().wrap(bytes)
        return response.writeWith(Mono.just(buffer))
    }
}

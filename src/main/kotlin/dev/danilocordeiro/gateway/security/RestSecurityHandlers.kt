package dev.danilocordeiro.gateway.security

import dev.danilocordeiro.gateway.web.ProblemDetailWriter
import dev.danilocordeiro.gateway.web.ProblemTypes
import dev.danilocordeiro.gateway.web.problemDetail
import dev.danilocordeiro.gateway.web.requestId
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.server.ServerAuthenticationEntryPoint
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Mono

/** Returned when a request has no valid JWT at all — missing, expired or unparsable. */
@Component
class RestAuthenticationEntryPoint(
    private val problemDetailWriter: ProblemDetailWriter,
) : ServerAuthenticationEntryPoint {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun commence(exchange: ServerWebExchange, ex: AuthenticationException): Mono<Void> {
        val requestId = exchange.requestId()
        log.atWarn()
            .addKeyValue("request_id", requestId)
            .addKeyValue("reason", ex.message)
            .log("Rejected unauthenticated request")
        val problem = problemDetail(
            status = HttpStatus.UNAUTHORIZED,
            type = ProblemTypes.UNAUTHENTICATED,
            title = "Unauthenticated",
            detail = "A valid bearer token is required for this endpoint.",
            requestId = requestId,
        )
        return problemDetailWriter.write(exchange.response, HttpStatus.UNAUTHORIZED, problem)
    }
}

/** Returned when the JWT is valid but missing the scope the endpoint requires. */
@Component
class RestAccessDeniedHandler(
    private val problemDetailWriter: ProblemDetailWriter,
) : ServerAccessDeniedHandler {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun handle(exchange: ServerWebExchange, denied: AccessDeniedException): Mono<Void> {
        val requestId = exchange.requestId()
        log.atWarn()
            .addKeyValue("request_id", requestId)
            .log("Rejected request lacking the required scope")
        val problem = problemDetail(
            status = HttpStatus.FORBIDDEN,
            type = ProblemTypes.FORBIDDEN,
            title = "Forbidden",
            detail = "The token does not carry the scope required for this endpoint.",
            requestId = requestId,
        )
        return problemDetailWriter.write(exchange.response, HttpStatus.FORBIDDEN, problem)
    }
}

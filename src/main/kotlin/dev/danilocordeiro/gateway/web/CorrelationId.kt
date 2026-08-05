package dev.danilocordeiro.gateway.web

import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.server.ServerRequest
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono
import java.util.UUID

const val REQUEST_ID_HEADER = "X-Request-Id"
const val REQUEST_ID_ATTRIBUTE = "gateway.requestId"

/**
 * Assigns a correlation id to every request before any other filter runs, so it is
 * present on auth failures, rate-limit rejections and downstream calls alike.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class CorrelationIdWebFilter : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val requestId = exchange.request.headers.getFirst(REQUEST_ID_HEADER)
            ?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString()

        exchange.attributes[REQUEST_ID_ATTRIBUTE] = requestId
        exchange.response.headers.set(REQUEST_ID_HEADER, requestId)

        return chain.filter(exchange)
    }
}

fun ServerWebExchange.requestId(): String =
    attributes[REQUEST_ID_ATTRIBUTE] as? String ?: "unknown"

fun ServerRequest.requestId(): String =
    attributes()[REQUEST_ID_ATTRIBUTE] as? String ?: "unknown"

package dev.danilocordeiro.gateway.routing

import dev.danilocordeiro.gateway.resilience.DownstreamResilienceDecorator
import dev.danilocordeiro.gateway.web.REQUEST_ID_HEADER
import dev.danilocordeiro.gateway.web.requestId
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.server.ServerRequest
import org.springframework.web.reactive.function.server.ServerResponse
import org.springframework.web.reactive.function.server.bodyToMono
import reactor.core.publisher.Mono

private const val SERVICE_NAME = "core"

/**
 * The gateway does not model ledger-core's request/response DTOs: it forwards the
 * body byte-for-byte and relays whatever status ledger-core returns. Owning a second
 * copy of those DTOs here would just be one more place for the two services to drift.
 */
@Component
class CoreTransactionHandler(
    @Qualifier(CORE_WEB_CLIENT) private val webClient: WebClient,
    private val resilience: DownstreamResilienceDecorator,
    private val errorMapper: DownstreamErrorMapper,
) {

    fun postTransaction(request: ServerRequest): Mono<ServerResponse> {
        val requestId = request.requestId()

        return request.bodyToMono<String>()
            .flatMap { body ->
                resilience.decorate(SERVICE_NAME) {
                    webClient.post()
                        .uri("/v1/transactions")
                        .header(REQUEST_ID_HEADER, requestId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .headers { headers ->
                            request.headers().header("Idempotency-Key").firstOrNull()?.let {
                                headers.set("Idempotency-Key", it)
                            }
                        }
                        .bodyValue(body)
                        .retrieve()
                        .toEntity(String::class.java)
                }
            }
            .flatMap { entity ->
                // Only Content-Type is relayed: hop-by-hop headers like Content-Length
                // and Transfer-Encoding must be recomputed for this response, not
                // copied from the downstream one.
                val builder = ServerResponse.status(entity.statusCode)
                entity.headers.contentType?.let { builder.contentType(it) }
                builder.bodyValue(entity.body ?: "")
            }
            .onErrorResume { ex -> errorMapper.mapToResponse(ex, SERVICE_NAME, requestId) }
    }
}

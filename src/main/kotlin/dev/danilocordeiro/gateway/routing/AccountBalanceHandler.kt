package dev.danilocordeiro.gateway.routing

import dev.danilocordeiro.gateway.resilience.DownstreamResilienceDecorator
import dev.danilocordeiro.gateway.web.REQUEST_ID_HEADER
import dev.danilocordeiro.gateway.web.requestId
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.server.ServerRequest
import org.springframework.web.reactive.function.server.ServerResponse
import reactor.core.publisher.Mono

private const val SERVICE_NAME = "query"

@Component
class AccountBalanceHandler(
    @Qualifier(QUERY_WEB_CLIENT) private val webClient: WebClient,
    private val resilience: DownstreamResilienceDecorator,
    private val errorMapper: DownstreamErrorMapper,
) {

    fun getBalance(request: ServerRequest): Mono<ServerResponse> {
        val requestId = request.requestId()
        val accountId = request.pathVariable("id")

        return resilience.decorate(SERVICE_NAME) {
            webClient.get()
                .uri("/v1/accounts/{id}/balance", accountId)
                .header(REQUEST_ID_HEADER, requestId)
                .retrieve()
                .toEntity(String::class.java)
        }
            .flatMap { entity ->
                val builder = ServerResponse.status(entity.statusCode)
                entity.headers.contentType?.let { builder.contentType(it) }
                builder.bodyValue(entity.body ?: "")
            }
            .onErrorResume { ex -> errorMapper.mapToResponse(ex, SERVICE_NAME, requestId) }
    }
}

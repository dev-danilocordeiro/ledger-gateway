package dev.danilocordeiro.gateway.routing

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.reactive.function.server.RouterFunction
import org.springframework.web.reactive.function.server.ServerResponse
import org.springframework.web.reactive.function.server.router

@Configuration
class RouterConfig {

    @Bean
    fun downstreamRoutes(
        coreTransactionHandler: CoreTransactionHandler,
        accountBalanceHandler: AccountBalanceHandler,
    ): RouterFunction<ServerResponse> = router {
        POST("/v1/transactions", coreTransactionHandler::postTransaction)
        GET("/v1/accounts/{id}/balance", accountBalanceHandler::getBalance)
    }
}

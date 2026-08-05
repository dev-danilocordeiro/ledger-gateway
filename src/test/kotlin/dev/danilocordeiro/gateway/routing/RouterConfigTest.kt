package dev.danilocordeiro.gateway.routing

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.web.reactive.function.server.ServerResponse
import kotlin.test.Test

class RouterConfigTest {

    private val coreHandler = mockk<CoreTransactionHandler>()
    private val queryHandler = mockk<AccountBalanceHandler>()
    private val router = RouterConfig().downstreamRoutes(coreHandler, queryHandler)
    private val client = WebTestClient.bindToRouterFunction(router).build()

    @Test
    fun `routes POST v1 transactions to the core handler only`() {
        every { coreHandler.postTransaction(any()) } returns ServerResponse.ok().build()

        client.post().uri("/v1/transactions").exchange().expectStatus().isOk

        verify(exactly = 1) { coreHandler.postTransaction(any()) }
        verify(exactly = 0) { queryHandler.getBalance(any()) }
    }

    @Test
    fun `routes GET v1 accounts id balance to the query handler only`() {
        every { queryHandler.getBalance(any()) } returns ServerResponse.ok().build()

        client.get().uri("/v1/accounts/acc-1/balance").exchange().expectStatus().isOk

        verify(exactly = 1) { queryHandler.getBalance(any()) }
        verify(exactly = 0) { coreHandler.postTransaction(any()) }
    }
}

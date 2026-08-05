package dev.danilocordeiro.gateway.routing

import dev.danilocordeiro.gateway.config.GatewayProperties
import io.netty.channel.ChannelOption
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.web.reactive.function.client.WebClient
import reactor.netty.http.client.HttpClient

const val CORE_WEB_CLIENT = "coreWebClient"
const val QUERY_WEB_CLIENT = "queryWebClient"

@Configuration
class WebClientConfig(private val properties: GatewayProperties) {

    @Bean(CORE_WEB_CLIENT)
    fun coreWebClient(): WebClient = buildClient(properties.downstream.core)

    @Bean(QUERY_WEB_CLIENT)
    fun queryWebClient(): WebClient = buildClient(properties.downstream.query)

    private fun buildClient(service: GatewayProperties.Downstream.Service): WebClient {
        val httpClient = HttpClient.create()
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, service.connectTimeout.toMillis().toInt())
            .responseTimeout(service.responseTimeout)

        return WebClient.builder()
            .baseUrl(service.baseUrl)
            .clientConnector(ReactorClientHttpConnector(httpClient))
            .build()
    }
}

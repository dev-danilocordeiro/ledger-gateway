package dev.danilocordeiro.gateway

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication

@SpringBootApplication
@ConfigurationPropertiesScan
class LedgerGatewayApplication

fun main(args: Array<String>) {
	runApplication<LedgerGatewayApplication>(*args)
}

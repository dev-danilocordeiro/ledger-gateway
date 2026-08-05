package dev.danilocordeiro.gateway.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity
import org.springframework.security.config.web.server.ServerHttpSecurity
import org.springframework.security.config.web.server.invoke
import org.springframework.security.web.server.SecurityWebFilterChain
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers.pathMatchers
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsConfigurationSource
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource

/**
 * Scopes are read from the JWT `scope` claim via Spring Security's default
 * JwtGrantedAuthoritiesConverter, which prefixes each scope with SCOPE_ — so
 * "ledger:write" becomes the authority "SCOPE_ledger:write" checked below.
 *
 * The actuator endpoints are permitAll at the application layer: this service assumes
 * Prometheus and the container orchestrator reach it over a network Keycloak clients
 * cannot reach, not that scraping is itself a privileged operation. In a deployment
 * without that network boundary, actuator would need its own bearer check.
 */
@Configuration
@EnableWebFluxSecurity
class SecurityConfig(
    private val authEntryPoint: RestAuthenticationEntryPoint,
    private val accessDeniedHandler: RestAccessDeniedHandler,
) {

    @Bean
    fun securityWebFilterChain(http: ServerHttpSecurity): SecurityWebFilterChain {
        return http {
            csrf { disable() }
            cors { configurationSource = corsConfigurationSource() }
            authorizeExchange {
                authorize("/actuator/**", permitAll)
                authorize(pathMatchers(HttpMethod.POST, "/v1/transactions"), hasAuthority("SCOPE_ledger:write"))
                authorize(pathMatchers(HttpMethod.GET, "/v1/accounts/*/balance"), hasAuthority("SCOPE_ledger:read"))
                authorize(anyExchange, authenticated)
            }
            oauth2ResourceServer {
                jwt { }
            }
            exceptionHandling {
                authenticationEntryPoint = authEntryPoint
                accessDeniedHandler = this@SecurityConfig.accessDeniedHandler
            }
        }
    }

    private fun corsConfigurationSource(): CorsConfigurationSource {
        val config = CorsConfiguration().apply {
            addAllowedOriginPattern("*")
            addAllowedMethod("*")
            addAllowedHeader("*")
        }
        return UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/**", config)
        }
    }
}

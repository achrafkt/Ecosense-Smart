package ma.emsi.ecosense.gateway.security;

import ma.emsi.ecosense.gateway.RequestHeaders;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Relais du jeton vers les services : la requête transmise porte exactement le JWT validé par la passerelle
 * (Authorization: Bearer). Le filtre TokenRelay de Spring Cloud Gateway ne s'applique qu'aux sessions oauth2Login
 * (OAuth2AuthenticationToken) et laisse passer tel quel un jeton porteur : ce filtre rend le relais explicite.
 * Sans authentification (ecosense.security.enabled=false), la requête n'est pas modifiée.
 */
@Component
public class JwtRelayFilter implements GlobalFilter, Ordered {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return exchange.getPrincipal()
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(auth -> RequestHeaders.avec(exchange, HttpHeaders.AUTHORIZATION,
                        "Bearer " + auth.getToken().getTokenValue()))
                .defaultIfEmpty(exchange)
                .flatMap(chain::filter);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 1;           // juste après CorrelationIdFilter
    }
}

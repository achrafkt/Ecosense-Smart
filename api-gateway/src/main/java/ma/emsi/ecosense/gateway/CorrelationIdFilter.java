package ma.emsi.ecosense.gateway;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.UUID;

/**
 * Ajoute l'en-tête X-Correlation-Id à la requête transmise au service s'il est absent (UUID),
 * et le renvoie dans la réponse pour relier les journaux de la passerelle et des services.
 */
@Component
public class CorrelationIdFilter implements GlobalFilter, Ordered {

    public static final String HEADER = "X-Correlation-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String recu = exchange.getRequest().getHeaders().getFirst(HEADER);
        String id = recu == null || recu.isBlank() ? UUID.randomUUID().toString() : recu;
        ServerWebExchange ex = recu == null || recu.isBlank()
                ? exchange.mutate().request(r -> r.headers(h -> h.set(HEADER, id))).build()
                : exchange;
        ex.getResponse().beforeCommit(() -> {
            ex.getResponse().getHeaders().set(HEADER, id);
            return Mono.empty();
        });
        return chain.filter(ex);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}

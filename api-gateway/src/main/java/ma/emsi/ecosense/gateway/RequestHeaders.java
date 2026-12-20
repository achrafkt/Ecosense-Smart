package ma.emsi.ecosense.gateway;

import org.springframework.http.HttpHeaders;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.web.server.ServerWebExchange;

/**
 * Remplace un en-tête de la requête transmise au service. Avec Spring Security, les en-têtes de la requête sont des
 * vues en lecture seule imbriquées : exchange.mutate().request(r -> r.headers(h -> h.set(...))) lève
 * UnsupportedOperationException. On transmet donc une copie modifiable, par un décorateur de la requête.
 */
public final class RequestHeaders {

    private RequestHeaders() {
    }

    public static ServerWebExchange avec(ServerWebExchange exchange, String nom, String valeur) {
        HttpHeaders copie = new HttpHeaders();
        copie.putAll(exchange.getRequest().getHeaders());
        copie.set(nom, valeur);
        return exchange.mutate().request(new ServerHttpRequestDecorator(exchange.getRequest()) {
            @Override
            public HttpHeaders getHeaders() {
                return copie;
            }
        }).build();
    }
}

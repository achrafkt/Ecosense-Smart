package ma.emsi.ecosense.gateway;

import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Routes publiques. Ne sont volontairement PAS exposés (404 à la passerelle) :
 * <ul>
 *   <li>POST /api/alerts/evaluate et /api/alerts/reevaluate : appels internes de service à service ;</li>
 *   <li>ai-inference : appelé uniquement par prediction-service (OpenFeign).</li>
 * </ul>
 * TODO sprint 3 : limiter le débit (RequestRateLimiter + Redis, KeyResolver par adresse cliente), par exemple
 * <pre>
 *   .filters(f -> f.requestRateLimiter(c -> c.setRateLimiter(redisRateLimiter).setKeyResolver(ipKeyResolver)))
 * </pre>
 */
@Configuration
public class GatewayRoutes {

    public static final String[] ALERTES_INTERNES = {"/api/alerts/evaluate", "/api/alerts/reevaluate"};

    @Bean
    public RouteLocator ecosenseRoutes(RouteLocatorBuilder builder) {
        return builder.routes()
                .route("observation-service", r -> r
                        .path("/api/data/**", "/api/observations/**", "/api/capteurs/**")
                        .uri("lb://observation-service"))
                .route("prediction-service", r -> r
                        .path("/api/predictions/**")
                        .uri("lb://prediction-service"))
                .route("environment-alert-service", r -> r
                        .path("/api/alerts/**", "/api/rules/**")
                        .and().not(p -> p.path(ALERTES_INTERNES))
                        .uri("lb://environment-alert-service"))
                .build();
    }
}

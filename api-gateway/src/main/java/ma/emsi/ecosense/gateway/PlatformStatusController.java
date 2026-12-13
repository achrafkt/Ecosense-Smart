package ma.emsi.ecosense.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * État de la plateforme pour le tableau de bord :
 * <ul>
 *   <li>un service est UP s'il a au moins une instance UP dans Eureka (ai-inference compris, sans exposer ses routes) ;</li>
 *   <li>rabbitmq est UP si son API de management répond « ok » à /api/health/checks/alarms (pas d'alarme mémoire
 *       ou disque), avec l'utilisateur api-gateway (tag monitoring, sans accès AMQP).</li>
 * </ul>
 */
@RestController
public class PlatformStatusController {

    static final List<String> SERVICES = List.of("observation-service", "prediction-service",
            "environment-alert-service", "ai-inference");

    private final DiscoveryClient discovery;
    private final WebClient rabbitManagement;

    public PlatformStatusController(DiscoveryClient discovery, WebClient.Builder builder,
                                    @Value("${ecosense.rabbitmq.management-url:http://localhost:15672}") String url,
                                    @Value("${ecosense.rabbitmq.username:api-gateway}") String utilisateur,
                                    @Value("${ecosense.rabbitmq.password:api-gateway-dev}") String motDePasse) {
        this.discovery = discovery;
        this.rabbitManagement = builder.clone().baseUrl(url)
                .defaultHeaders(h -> h.setBasicAuth(utilisateur, motDePasse)).build();
    }

    @GetMapping("/api/platform/status")
    public Mono<Map<String, String>> status() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String s : SERVICES) out.put(s, discovery.getInstances(s).isEmpty() ? "DOWN" : "UP");
        return rabbitmq().map(etat -> {
            out.put("rabbitmq", etat);
            return out;
        });
    }

    private Mono<String> rabbitmq() {
        return rabbitManagement.get().uri("/api/health/checks/alarms").retrieve()
                .bodyToMono(Map.class)
                .map(b -> "ok".equals(b.get("status")) ? "UP" : "DOWN")
                .timeout(Duration.ofSeconds(2))
                .onErrorReturn("DOWN");
    }
}

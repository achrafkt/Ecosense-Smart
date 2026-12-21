package ma.emsi.ecosense.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * État de la plateforme pour le tableau de bord :
 * <ul>
 *   <li>un service est UP s'il a au moins une instance UP dans Eureka (ai-inference compris, sans exposer ses routes) ;</li>
 *   <li>rabbitmq est UP si son API de management répond « ok » à /api/health/checks/alarms (pas d'alarme mémoire
 *       ou disque), avec l'utilisateur api-gateway (tag monitoring, sans accès AMQP) ;</li>
 *   <li>keycloak est UP si /health/ready (port de management 9000, réseau interne) répond « UP » ;</li>
 *   <li>prometheus, grafana et zipkin (profil compose « obs ») : présents dans la réponse seulement si leur nom
 *       d'hôte est résolu sur le réseau (profil actif), UP s'ils répondent 2xx sur leur route de santé, sinon DOWN.</li>
 * </ul>
 * Route publique (pas de jeton) : le tableau de bord l'affiche avant même la connexion.
 */
@RestController
public class PlatformStatusController {

    static final List<String> SERVICES = List.of("observation-service", "prediction-service",
            "environment-alert-service", "ai-inference");

    private final DiscoveryClient discovery;
    private final WebClient rabbitManagement;
    private final WebClient keycloak;
    private final String keycloakHealth;
    private final Map<String, String> observabilite = new LinkedHashMap<>();

    public PlatformStatusController(DiscoveryClient discovery, WebClient.Builder builder,
                                    @Value("${ecosense.rabbitmq.management-url:http://localhost:15672}") String url,
                                    @Value("${ecosense.rabbitmq.username:api-gateway}") String utilisateur,
                                    @Value("${ecosense.rabbitmq.password:}") String motDePasse,
                                    @Value("${ecosense.keycloak.health-url:http://localhost:9000/health/ready}")
                                    String keycloakHealth,
                                    @Value("${ecosense.observability.prometheus-url:http://prometheus:9090/-/healthy}")
                                    String prometheus,
                                    @Value("${ecosense.observability.grafana-url:http://grafana:3000/api/health}")
                                    String grafana,
                                    @Value("${ecosense.observability.zipkin-url:http://zipkin:9411/health}")
                                    String zipkin) {
        this.discovery = discovery;
        this.keycloak = builder.clone().build();
        this.keycloakHealth = keycloakHealth;
        observabilite.put("prometheus", prometheus);
        observabilite.put("grafana", grafana);
        observabilite.put("zipkin", zipkin);
        this.rabbitManagement = builder.clone().baseUrl(url)
                .defaultHeaders(h -> h.setBasicAuth(utilisateur, motDePasse)).build();
    }

    @GetMapping("/api/platform/status")
    public Mono<Map<String, String>> status() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String s : SERVICES) out.put(s, discovery.getInstances(s).isEmpty() ? "DOWN" : "UP");
        List<Mono<Optional<Map.Entry<String, String>>>> optionnels = observabilite.entrySet().stream()
                .map(e -> optionnel(e.getKey(), e.getValue())).toList();
        return Mono.zip(rabbitmq(), keycloak(), Mono.zip(optionnels, tous -> tous)).map(etats -> {
            out.put("rabbitmq", etats.getT1());
            out.put("keycloak", etats.getT2());
            for (Object o : etats.getT3()) {
                @SuppressWarnings("unchecked") Optional<Map.Entry<String, String>> e = (Optional<Map.Entry<String, String>>) o;
                e.ifPresent(x -> out.put(x.getKey(), x.getValue()));
            }
            return out;
        });
    }

    /** Composant du profil « obs » : absent (vide) si son nom d'hôte n'est pas résolu, sinon UP (2xx) ou DOWN. */
    private Mono<Optional<Map.Entry<String, String>>> optionnel(String nom, String url) {
        return Mono.fromCallable(() -> resolu(url)).subscribeOn(Schedulers.boundedElastic())
                .flatMap(present -> {
                    if (!present) return Mono.just(Optional.<Map.Entry<String, String>>empty());
                    return keycloak.get().uri(url).retrieve().toBodilessEntity()
                            .map(r -> r.getStatusCode().is2xxSuccessful() ? "UP" : "DOWN")
                            .timeout(Duration.ofSeconds(2)).onErrorReturn("DOWN")
                            .map(etat -> Optional.of(Map.entry(nom, etat)));
                });
    }

    private static boolean resolu(String url) {
        try {
            InetAddress.getByName(URI.create(url).getHost());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Mono<String> keycloak() {
        return keycloak.get().uri(keycloakHealth).retrieve()
                .bodyToMono(Map.class)
                .map(b -> "UP".equals(b.get("status")) ? "UP" : "DOWN")
                .timeout(Duration.ofSeconds(2))
                .onErrorReturn("DOWN");
    }

    private Mono<String> rabbitmq() {
        return rabbitManagement.get().uri("/api/health/checks/alarms").retrieve()
                .bodyToMono(Map.class)
                .map(b -> "ok".equals(b.get("status")) ? "UP" : "DOWN")
                .timeout(Duration.ofSeconds(2))
                .onErrorReturn("DOWN");
    }
}

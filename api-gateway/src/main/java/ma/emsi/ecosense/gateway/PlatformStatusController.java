package ma.emsi.ecosense.gateway;

import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * État de la plateforme pour le tableau de bord : un service est UP s'il a au moins une instance UP dans Eureka
 * (ai-inference compris, sans exposer ses routes).
 */
@RestController
public class PlatformStatusController {

    static final List<String> SERVICES = List.of("observation-service", "prediction-service",
            "environment-alert-service", "ai-inference");

    private final DiscoveryClient discovery;

    public PlatformStatusController(DiscoveryClient discovery) {
        this.discovery = discovery;
    }

    @GetMapping("/api/platform/status")
    public Map<String, String> status() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String s : SERVICES) out.put(s, discovery.getInstances(s).isEmpty() ? "DOWN" : "UP");
        return out;
    }
}

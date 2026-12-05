package ma.emsi.ecosense.observation.service;

import ma.emsi.ecosense.observation.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.List;

/**
 * Transmet les mesures valides à environment-alert-service (POST /api/alerts/evaluate, liste JSON),
 * par paquets, de façon asynchrone : une indisponibilité du service d'alerte ne fait pas échouer l'import.
 */
@Component
public class AlertNotifier {

    private static final Logger log = LoggerFactory.getLogger(AlertNotifier.class);

    private final RestClient client;
    private final boolean enabled;
    private final int chunk;

    public AlertNotifier(RestClient alertRestClient,
                         @Value("${ecosense.alert-service.enabled:true}") boolean enabled,
                         @Value("${ecosense.alert-service.chunk-size:500}") int chunk) {
        this.client = alertRestClient;
        this.enabled = enabled;
        this.chunk = chunk;
    }

    @Async
    public void notifier(List<ObservationDto> mesures) {
        if (!enabled || mesures.isEmpty()) return;
        for (int i = 0; i < mesures.size(); i += chunk) {
            List<ObservationDto> part = mesures.subList(i, Math.min(i + chunk, mesures.size()));
            try {
                client.post().uri("/api/alerts/evaluate").body(part).retrieve().toBodilessEntity();
            } catch (RestClientException e) {
                log.warn("Service d'alerte injoignable ({}), {} mesures non évaluées", e.getMessage(),
                        mesures.size() - i);
                return;
            }
        }
        log.info("{} mesures transmises au service d'alerte", mesures.size());
    }
}

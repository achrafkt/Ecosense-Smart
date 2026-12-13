package ma.emsi.ecosense.observation.service;

import feign.FeignException;
import ma.emsi.ecosense.observation.client.AlertFeignClient;
import ma.emsi.ecosense.observation.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Transmet les mesures valides à environment-alert-service (POST /api/alerts/evaluate, liste JSON),
 * par paquets (OpenFeign, résolu par Eureka), de façon asynchrone : une indisponibilité du service d'alerte
 * ne fait pas échouer l'import.
 */
@Component
public class AlertNotifier {

    private static final Logger log = LoggerFactory.getLogger(AlertNotifier.class);

    private final AlertFeignClient client;
    private final boolean enabled;
    private final int chunk;

    public AlertNotifier(AlertFeignClient client,
                         @Value("${ecosense.alert-service.enabled:true}") boolean enabled,
                         @Value("${ecosense.alert-service.chunk-size:500}") int chunk) {
        this.client = client;
        this.enabled = enabled;
        this.chunk = chunk;
    }

    @Async
    public void notifier(List<ObservationDto> mesures) {
        if (!enabled || mesures.isEmpty()) return;
        for (int i = 0; i < mesures.size(); i += chunk) {
            List<ObservationDto> part = mesures.subList(i, Math.min(i + chunk, mesures.size()));
            try {
                client.evaluer(part);
            } catch (FeignException e) {
                log.warn("Service d'alerte injoignable ({}), {} mesures non évaluées", e.getMessage(),
                        mesures.size() - i);
                return;
            }
        }
        log.info("{} mesures transmises au service d'alerte", mesures.size());
    }
}

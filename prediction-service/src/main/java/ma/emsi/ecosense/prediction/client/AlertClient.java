package ma.emsi.ecosense.prediction.client;

import feign.FeignException;
import ma.emsi.ecosense.prediction.client.feign.AlertFeignClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/** Demande à environment-alert-service de réévaluer une période une fois les prévisions disponibles. */
@Component
public class AlertClient {

    private static final Logger log = LoggerFactory.getLogger(AlertClient.class);

    private final AlertFeignClient feign;

    public AlertClient(AlertFeignClient feign) {
        this.feign = feign;
    }

    public Map<String, Object> reevaluer(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        try {
            Map<String, Object> r = feign.reevaluer(capteurCode, ObservationClient.ISO.format(debut),
                    ObservationClient.ISO.format(fin));
            return r == null ? Map.of() : r;
        } catch (FeignException e) {
            log.warn("Réévaluation des alertes impossible : {}", e.getMessage());
            return Map.of("erreur", "environment-alert-service injoignable");
        }
    }
}

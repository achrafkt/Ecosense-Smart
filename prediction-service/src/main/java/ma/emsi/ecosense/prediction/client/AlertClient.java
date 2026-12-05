package ma.emsi.ecosense.prediction.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.LocalDateTime;
import java.util.Map;

/** Demande à environment-alert-service de réévaluer une période une fois les prévisions disponibles. */
@Component
public class AlertClient {

    private static final Logger log = LoggerFactory.getLogger(AlertClient.class);

    private final RestClient client;

    public AlertClient(RestClient alertRestClient) {
        this.client = alertRestClient;
    }

    public Map<String, Object> reevaluer(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        try {
            Map<String, Object> r = client.post().uri(u -> u.path("/api/alerts/reevaluate")
                            .queryParam("capteurCode", capteurCode)
                            .queryParam("debut", ObservationClient.ISO.format(debut))
                            .queryParam("fin", ObservationClient.ISO.format(fin)).build())
                    .retrieve().body(new ParameterizedTypeReference<Map<String, Object>>() {
                    });
            return r == null ? Map.of() : r;
        } catch (RestClientException e) {
            log.warn("Réévaluation des alertes impossible : {}", e.getMessage());
            return Map.of("erreur", "environment-alert-service injoignable");
        }
    }
}

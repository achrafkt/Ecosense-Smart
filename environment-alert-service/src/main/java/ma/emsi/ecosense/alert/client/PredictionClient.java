package ma.emsi.ecosense.alert.client;

import ma.emsi.ecosense.alert.dto.PredictionValueDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Lecture des valeurs prévues dans prediction-service.
 * Contrat : GET /api/predictions/values?capteurCode=..&debut=..&fin=..&horizon=1
 * -> liste de {previsionId, cible, variable, horizon, valeur}, une entrée par instant cible et variable.
 */
@Component
public class PredictionClient {

    private static final Logger log = LoggerFactory.getLogger(PredictionClient.class);
    private static final ParameterizedTypeReference<List<PredictionValueDto>> LIST = new ParameterizedTypeReference<>() {
    };

    private final RestClient client;

    public PredictionClient(RestClient predictionRestClient) {
        this.client = predictionRestClient;
    }

    public List<PredictionValueDto> valeurs(String capteurCode, LocalDateTime debut, LocalDateTime fin, int horizon) {
        try {
            List<PredictionValueDto> l = client.get().uri(u -> u.path("/api/predictions/values")
                            .queryParam("capteurCode", capteurCode)
                            .queryParam("debut", ObservationClient.ISO.format(debut))
                            .queryParam("fin", ObservationClient.ISO.format(fin))
                            .queryParam("horizon", horizon).build())
                    .retrieve().body(LIST);
            return l == null ? List.of() : l;
        } catch (RestClientException e) {
            log.warn("prediction-service injoignable, règles d'écart ignorées : {}", e.getMessage());
            return List.of();
        }
    }
}

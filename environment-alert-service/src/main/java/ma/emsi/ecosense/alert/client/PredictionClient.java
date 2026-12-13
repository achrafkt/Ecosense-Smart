package ma.emsi.ecosense.alert.client;

import feign.FeignException;
import ma.emsi.ecosense.alert.client.feign.PredictionFeignClient;
import ma.emsi.ecosense.alert.dto.PredictionValueDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Lecture des valeurs prévues dans prediction-service (OpenFeign).
 * Contrat : GET /api/predictions/values?capteurCode=..&debut=..&fin=..&horizon=1
 * -> liste de {previsionId, cible, variable, horizon, valeur}, une entrée par instant cible et variable.
 */
@Component
public class PredictionClient {

    private static final Logger log = LoggerFactory.getLogger(PredictionClient.class);

    private final PredictionFeignClient feign;

    public PredictionClient(PredictionFeignClient feign) {
        this.feign = feign;
    }

    public List<PredictionValueDto> valeurs(String capteurCode, LocalDateTime debut, LocalDateTime fin, int horizon) {
        try {
            List<PredictionValueDto> l = feign.valeurs(capteurCode, ObservationClient.ISO.format(debut),
                    ObservationClient.ISO.format(fin), horizon);
            return l == null ? List.of() : l;
        } catch (FeignException e) {
            log.warn("prediction-service injoignable, règles d'écart ignorées : {}", e.getMessage());
            return List.of();
        }
    }
}

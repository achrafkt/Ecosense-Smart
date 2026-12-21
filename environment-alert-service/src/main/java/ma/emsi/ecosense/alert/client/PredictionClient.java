package ma.emsi.ecosense.alert.client;

import feign.FeignException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import ma.emsi.ecosense.alert.client.feign.PredictionFeignClient;
import ma.emsi.ecosense.alert.dto.PredictionValueDto;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Lecture des valeurs prévues dans prediction-service (OpenFeign).
 * Contrat : GET /api/predictions/values?capteurCode=..&debut=..&fin=..&horizon=1
 * -> liste de {previsionId, cible, variable, horizon, valeur}, une entrée par instant cible et variable.
 * GET rejouable : nouvelles tentatives Resilience4j « predictionValues » (backoff exponentiel) si le service est
 * injoignable ou répond 5xx ; au-delà, {@link PrevisionsIndisponiblesException}.
 */
@Component
public class PredictionClient {

    public static final String RETRY = "predictionValues";

    private final PredictionFeignClient feign;
    private final Retry retry;

    public PredictionClient(PredictionFeignClient feign, RetryRegistry retries) {
        this.feign = feign;
        this.retry = retries.retry(RETRY);
    }

    public List<PredictionValueDto> valeurs(String capteurCode, LocalDateTime debut, LocalDateTime fin, int horizon) {
        try {
            List<PredictionValueDto> l = retry.executeSupplier(() -> feign.valeurs(capteurCode,
                    ObservationClient.ISO.format(debut), ObservationClient.ISO.format(fin), horizon));
            return l == null ? List.of() : l;
        } catch (FeignException e) {
            throw new PrevisionsIndisponiblesException("prediction-service injoignable : " + e.getMessage(), e);
        }
    }

    /** Prévisions illisibles (prediction-service arrêté ou en erreur) : la règle d'écart ne peut pas être évaluée. */
    public static class PrevisionsIndisponiblesException extends RuntimeException {
        public PrevisionsIndisponiblesException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}

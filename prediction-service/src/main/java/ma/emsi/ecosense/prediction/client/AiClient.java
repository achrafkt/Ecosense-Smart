package ma.emsi.ecosense.prediction.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import ma.emsi.ecosense.prediction.client.feign.AiBatchFeignClient;
import ma.emsi.ecosense.prediction.client.feign.AiPredictFeignClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.service.InputRejectedException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/**
 * Appels à ai-inference (FastAPI, OpenFeign), protégés par le disjoncteur Resilience4j « aiInference »
 * (configuration : resilience4j.circuitbreaker.instances.aiInference) :
 * <ul>
 *   <li>un 422 du modèle devient un 422 et n'est pas compté comme une panne (ignoré par le disjoncteur) ;</li>
 *   <li>toute autre erreur (service arrêté, absent d'Eureka, 5xx, délai dépassé) devient un 503 et compte comme
 *       un échec ;</li>
 *   <li>disjoncteur ouvert : 503 immédiat, sans appel réseau, jusqu'à la fin de la période d'ouverture puis
 *       quelques appels d'essai (half-open).</li>
 * </ul>
 * Pas de nouvelle tentative : ce sont des POST (calcul coûteux, à ne pas répéter en cas de délai dépassé).
 */
@Component
public class AiClient {

    public static final String CIRCUIT = "aiInference";

    private final AiPredictFeignClient predict;
    private final AiBatchFeignClient batch;
    private final ObjectMapper mapper;
    private final CircuitBreaker disjoncteur;

    public AiClient(AiPredictFeignClient predict, AiBatchFeignClient batch, ObjectMapper mapper,
                    CircuitBreakerRegistry disjoncteurs) {
        this.predict = predict;
        this.batch = batch;
        this.mapper = mapper;
        this.disjoncteur = disjoncteurs.circuitBreaker(CIRCUIT);
    }

    public AiDtos.PredictResponse predict(AiDtos.PredictRequest req) {
        return call(() -> predict.predict(req));
    }

    public AiDtos.BatchResponse batch(AiDtos.BatchRequest req) {
        return call(() -> batch.batch(req));
    }

    private <T> T call(Supplier<T> s) {
        try {
            return disjoncteur.executeSupplier(() -> traduire(s));
        } catch (CallNotPermittedException e) {
            throw new UpstreamException("ai-inference indisponible : disjoncteur " + CIRCUIT + " ouvert, "
                    + "nouvel essai dans quelques secondes");
        }
    }

    private <T> T traduire(Supplier<T> s) {
        try {
            return s.get();
        } catch (FeignException e) {
            if (e.status() >= 400 && e.status() < 500) throw rejet(e);
            throw new UpstreamException("ai-inference injoignable : " + e.getMessage());
        } catch (RuntimeException e) {
            // ex. jeton client credentials indisponible, équilibreur sans instance
            throw new UpstreamException("ai-inference injoignable : " + e.getMessage());
        }
    }

    private RuntimeException rejet(FeignException e) {
        String detail = e.contentUTF8();
        try {
            JsonNode n = mapper.readTree(detail);
            if (n.has("detail")) detail = n.get("detail").toString().replace("\"", "");
        } catch (Exception ignored) {
            // corps non JSON : message brut
        }
        return e.status() == 422 ? new InputRejectedException("ai-inference : " + detail)
                : new UpstreamException("ai-inference : " + e.status() + " " + detail);
    }
}

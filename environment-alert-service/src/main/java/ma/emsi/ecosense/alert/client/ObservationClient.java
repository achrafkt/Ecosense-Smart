package ma.emsi.ecosense.alert.client;

import feign.FeignException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import ma.emsi.ecosense.alert.client.feign.ObservationFeignClient;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Lecture des séries horaires dans observation-service (OpenFeign). GET rejouable : nouvelles tentatives
 * Resilience4j « observationService » (backoff exponentiel) si le service est injoignable ou répond 5xx.
 */
@Component
public class ObservationClient {

    private static final Logger log = LoggerFactory.getLogger(ObservationClient.class);
    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    public static final String RETRY = "observationService";

    private final ObservationFeignClient feign;
    private final Retry retry;

    public ObservationClient(ObservationFeignClient feign, RetryRegistry retries) {
        this.feign = feign;
        this.retry = retries.retry(RETRY);
    }

    /** Toutes les mesures de [debut, fin]. */
    public List<ObservationDto> intervalle(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        try {
            List<ObservationDto> l = retry.executeSupplier(
                    () -> feign.intervalle(capteurCode, ISO.format(debut), ISO.format(fin)));
            return l == null ? List.of() : l;
        } catch (FeignException e) {
            log.warn("observation-service injoignable : {}", e.getMessage());
            return List.of();
        }
    }
}

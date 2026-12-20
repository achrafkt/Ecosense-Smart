package ma.emsi.ecosense.prediction.client;

import feign.FeignException;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import ma.emsi.ecosense.prediction.client.feign.ObservationFeignClient;
import ma.emsi.ecosense.prediction.dto.ObservationDto;
import ma.emsi.ecosense.prediction.service.NotFoundException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.function.Supplier;

/**
 * Lecture des séries d'observation-service (OpenFeign) : 404 -> capteur inconnu, autre erreur -> 503.
 * GET rejouable : nouvelles tentatives Resilience4j « observationService » (backoff exponentiel) si le service est
 * injoignable ou répond 5xx (voir {@link LectureRejouable}).
 */
@Component
public class ObservationClient {

    public static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    public static final String RETRY = "observationService";

    private final ObservationFeignClient feign;
    private final Retry retry;

    public ObservationClient(ObservationFeignClient feign, RetryRegistry retries) {
        this.feign = feign;
        this.retry = retries.retry(RETRY);
    }

    /** Les `heures` dernières mesures se terminant à `fin` (ou à la dernière mesure si fin est null). */
    public List<ObservationDto> fenetre(String capteurCode, int heures, LocalDateTime fin) {
        return call(() -> feign.fenetre(capteurCode, heures, fin == null ? null : ISO.format(fin)), capteurCode);
    }

    public List<ObservationDto> intervalle(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        return call(() -> feign.intervalle(capteurCode, ISO.format(debut), ISO.format(fin)), capteurCode);
    }

    private List<ObservationDto> call(Supplier<List<ObservationDto>> s, String capteurCode) {
        try {
            List<ObservationDto> l = retry.executeSupplier(s);
            return l == null ? List.of() : l;
        } catch (FeignException.NotFound e) {
            throw new NotFoundException("Capteur " + capteurCode + " inconnu d'observation-service");
        } catch (FeignException e) {
            throw new UpstreamException("observation-service injoignable : " + e.getMessage());
        }
    }
}

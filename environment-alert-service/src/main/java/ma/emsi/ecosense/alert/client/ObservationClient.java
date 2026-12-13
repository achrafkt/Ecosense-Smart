package ma.emsi.ecosense.alert.client;

import feign.FeignException;
import ma.emsi.ecosense.alert.client.feign.ObservationFeignClient;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Lecture des séries horaires dans observation-service (OpenFeign). */
@Component
public class ObservationClient {

    private static final Logger log = LoggerFactory.getLogger(ObservationClient.class);
    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final ObservationFeignClient feign;

    public ObservationClient(ObservationFeignClient feign) {
        this.feign = feign;
    }

    /** Toutes les mesures de [debut, fin]. */
    public List<ObservationDto> intervalle(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        try {
            List<ObservationDto> l = feign.intervalle(capteurCode, ISO.format(debut), ISO.format(fin));
            return l == null ? List.of() : l;
        } catch (FeignException e) {
            log.warn("observation-service injoignable : {}", e.getMessage());
            return List.of();
        }
    }
}

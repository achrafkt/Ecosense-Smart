package ma.emsi.ecosense.alert.client;

import ma.emsi.ecosense.alert.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** Lecture des séries horaires dans observation-service. */
@Component
public class ObservationClient {

    private static final Logger log = LoggerFactory.getLogger(ObservationClient.class);
    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final ParameterizedTypeReference<List<ObservationDto>> LIST = new ParameterizedTypeReference<>() {
    };

    private final RestClient client;

    public ObservationClient(RestClient observationRestClient) {
        this.client = observationRestClient;
    }

    /** Toutes les mesures de [debut, fin]. */
    public List<ObservationDto> intervalle(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        try {
            List<ObservationDto> l = client.get().uri(u -> u.path("/api/observations")
                            .queryParam("capteurCode", capteurCode)
                            .queryParam("debut", ISO.format(debut))
                            .queryParam("fin", ISO.format(fin)).build())
                    .retrieve().body(LIST);
            return l == null ? List.of() : l;
        } catch (RestClientException e) {
            log.warn("observation-service injoignable : {}", e.getMessage());
            return List.of();
        }
    }
}

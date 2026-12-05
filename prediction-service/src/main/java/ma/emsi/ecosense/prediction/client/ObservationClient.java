package ma.emsi.ecosense.prediction.client;

import ma.emsi.ecosense.prediction.dto.ObservationDto;
import ma.emsi.ecosense.prediction.service.NotFoundException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Component
public class ObservationClient {

    public static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final ParameterizedTypeReference<List<ObservationDto>> LIST = new ParameterizedTypeReference<>() {
    };

    private final RestClient client;

    public ObservationClient(RestClient observationRestClient) {
        this.client = observationRestClient;
    }

    /** Les `heures` dernières mesures se terminant à `fin` (ou à la dernière mesure si fin est null). */
    public List<ObservationDto> fenetre(String capteurCode, int heures, LocalDateTime fin) {
        return call(() -> client.get().uri(u -> {
            u.path("/api/observations").queryParam("capteurCode", capteurCode).queryParam("heures", heures);
            if (fin != null) u.queryParam("fin", ISO.format(fin));
            return u.build();
        }).retrieve().body(LIST), capteurCode);
    }

    public List<ObservationDto> intervalle(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        return call(() -> client.get().uri(u -> u.path("/api/observations").queryParam("capteurCode", capteurCode)
                .queryParam("debut", ISO.format(debut)).queryParam("fin", ISO.format(fin)).build())
                .retrieve().body(LIST), capteurCode);
    }

    private List<ObservationDto> call(java.util.function.Supplier<List<ObservationDto>> s, String capteurCode) {
        try {
            List<ObservationDto> l = s.get();
            return l == null ? List.of() : l;
        } catch (HttpClientErrorException.NotFound e) {
            throw new NotFoundException("Capteur " + capteurCode + " inconnu d'observation-service");
        } catch (RestClientException e) {
            throw new UpstreamException("observation-service injoignable : " + e.getMessage());
        }
    }
}

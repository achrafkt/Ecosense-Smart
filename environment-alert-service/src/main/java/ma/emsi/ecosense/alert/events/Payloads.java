package ma.emsi.ecosense.alert.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ma.emsi.ecosense.alert.dto.ObservationDto;

import java.time.LocalDateTime;
import java.util.List;

/** Payloads (version 1) des événements consommés par environment-alert-service. */
public final class Payloads {

    private Payloads() {
    }

    /** observation.validated : au plus 500 mesures valides d'un import. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ObservationValidated(String capteurCode, Long importId, List<ObservationDto> observations) {
    }

    /** prediction.batch.completed : prévisions émises de debut à fin (heures d'émission), désormais lisibles. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PredictionBatchCompleted(String capteurCode, String modele, LocalDateTime debut, LocalDateTime fin,
                                           int nbPrevisions) {
    }
}

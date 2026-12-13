package ma.emsi.ecosense.observation.events;

import ma.emsi.ecosense.observation.dto.ObservationDto;

import java.util.List;

public final class ObservationEvents {

    private ObservationEvents() {
    }

    /** Événement applicatif (Spring) publié dans la transaction d'import, relayé vers RabbitMQ après commit. */
    public record ImportValide(String capteurCode, Long importId, List<ObservationDto> mesures, String traceId) {
    }

    /** Payload (version 1) de observation.validated : au plus 500 mesures valides d'un import. */
    public record ObservationValidated(String capteurCode, Long importId, List<ObservationDto> observations) {
    }
}

package ma.emsi.ecosense.prediction.events;

import java.time.LocalDateTime;

public final class PredictionEvents {

    private PredictionEvents() {
    }

    // ---- événements applicatifs (Spring), publiés dans la transaction, relayés vers RabbitMQ après commit

    public record PrevisionCreee(Long previsionId, String capteurCode, String modele, LocalDateTime dateEmission,
                                 Double latenceTotaleMs, String traceId) {
    }

    public record LotTermine(String capteurCode, String modele, LocalDateTime debut, LocalDateTime fin,
                             int nbPrevisions, String traceId) {
    }

    // ---- payloads (version 1)

    /** prediction.created : une prévision à la demande (POST /api/predictions). */
    public record PredictionCreated(Long previsionId, String capteurCode, String modele, LocalDateTime dateEmission,
                                    Double latenceTotaleMs) {
    }

    /** prediction.batch.completed : prévisions émises de debut à fin (heures d'émission) enregistrées. */
    public record PredictionBatchCompleted(String capteurCode, String modele, LocalDateTime debut, LocalDateTime fin,
                                           int nbPrevisions) {
    }
}

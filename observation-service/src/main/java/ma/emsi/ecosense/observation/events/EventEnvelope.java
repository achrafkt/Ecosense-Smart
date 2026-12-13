package ma.emsi.ecosense.observation.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Enveloppe commune des événements EcoSense (échange ecosense.events), identique dans chaque service.
 *
 * @param eventId    identifiant unique de l'événement
 * @param type       clé de routage, ex. observation.validated
 * @param version    version du schéma du payload (1)
 * @param occurredAt instant de l'événement (UTC, ISO-8601)
 * @param source     service émetteur
 * @param traceId    X-Correlation-Id de la requête d'origine (passerelle), propagé de service en service
 * @param payload    contenu propre au type
 */
public record EventEnvelope<T>(UUID eventId, String type, int version, Instant occurredAt, String source,
                               String traceId, T payload) {

    public static final int VERSION = 1;

    public static <T> EventEnvelope<T> of(String type, String source, String traceId, T payload) {
        return new EventEnvelope<>(UUID.randomUUID(), type, VERSION, Instant.now(), source, traceId, payload);
    }
}

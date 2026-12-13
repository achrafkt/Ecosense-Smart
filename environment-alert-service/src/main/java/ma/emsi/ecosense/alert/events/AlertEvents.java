package ma.emsi.ecosense.alert.events;

import ma.emsi.ecosense.alert.dto.AlerteDto;

/** Événements applicatifs (Spring) publiés dans la transaction, relayés vers RabbitMQ après commit. */
public final class AlertEvents {

    private AlertEvents() {
    }

    public record AlerteCreee(AlerteDto alerte, String traceId) {
    }

    public record AlerteAcquittee(AlerteDto alerte, String traceId) {
    }
}

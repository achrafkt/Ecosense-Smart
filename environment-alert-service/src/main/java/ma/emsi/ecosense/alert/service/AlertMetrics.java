package ma.emsi.ecosense.alert.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import ma.emsi.ecosense.alert.dto.AlerteDto;
import ma.emsi.ecosense.alert.events.AlertEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Compteur Micrometer ecosense.alerts.created (tags type, severite, variable), incrémenté APRÈS le commit de la
 * transaction qui a créé l'alerte : une évaluation annulée puis rejouée (violation d'unicité concurrente) ne compte
 * pas deux fois. Exposé par /actuator/prometheus sous le nom ecosense_alerts_total : le client Prometheus retire le
 * suffixe réservé « _created » du nom Micrometer ecosense.alerts.created.
 */
@Component
public class AlertMetrics {

    public static final String METRIQUE = "ecosense.alerts.created";

    private final MeterRegistry metriques;

    public AlertMetrics(MeterRegistry metriques) {
        this.metriques = metriques;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alerteCreee(AlertEvents.AlerteCreee e) {
        AlerteDto a = e.alerte();
        Counter.builder(METRIQUE).description("Alertes créées")
                .tag("type", String.valueOf(a.type())).tag("severite", String.valueOf(a.severite()))
                .tag("variable", String.valueOf(a.variable()))
                .register(metriques).increment();
    }
}

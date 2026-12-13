package ma.emsi.ecosense.observation.events;

import ma.emsi.ecosense.observation.dto.ObservationDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;

/**
 * Publie les mesures valides d'un import (observation.validated, paquets d'au plus 500 mesures) APRÈS le commit
 * de l'import : le consommateur ne reçoit jamais de mesures annulées. Remplace l'appel REST @Async
 * POST /api/alerts/evaluate (AlertNotifier). Messages persistants ; un broker injoignable est journalisé sans
 * faire échouer l'import déjà validé.
 */
@Component
public class ObservationEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(ObservationEventPublisher.class);

    private final RabbitTemplate rabbit;
    private final boolean enabled;
    private final int chunk;

    public ObservationEventPublisher(RabbitTemplate rabbit,
                                     @Value("${ecosense.events.enabled:true}") boolean enabled,
                                     @Value("${ecosense.events.chunk-size:500}") int chunk) {
        this.rabbit = rabbit;
        this.enabled = enabled;
        this.chunk = Math.max(1, Math.min(chunk, 500));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void importValide(ObservationEvents.ImportValide e) {
        if (!enabled || e.mesures().isEmpty()) return;
        int messages = 0;
        for (int i = 0; i < e.mesures().size(); i += chunk) {
            List<ObservationDto> part = List.copyOf(e.mesures().subList(i, Math.min(i + chunk, e.mesures().size())));
            EventEnvelope<ObservationEvents.ObservationValidated> env = EventEnvelope.of(Events.OBSERVATION_VALIDATED,
                    Events.SOURCE, e.traceId(), new ObservationEvents.ObservationValidated(e.capteurCode(), e.importId(), part));
            try {
                rabbit.convertAndSend(Events.EXCHANGE, Events.OBSERVATION_VALIDATED, env, m -> {
                    m.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                    m.getMessageProperties().setMessageId(env.eventId().toString());
                    m.getMessageProperties().setHeader(TraceContext.HEADER, e.traceId());
                    return m;
                });
                messages++;
            } catch (AmqpException ex) {
                log.error("Import {} : broker injoignable ({}), {} mesures non publiées", e.importId(), ex.getMessage(),
                        e.mesures().size() - i);
                return;
            }
        }
        log.info("Import {} : {} mesures publiées ({} messages {})", e.importId(), e.mesures().size(), messages,
                Events.OBSERVATION_VALIDATED);
    }
}

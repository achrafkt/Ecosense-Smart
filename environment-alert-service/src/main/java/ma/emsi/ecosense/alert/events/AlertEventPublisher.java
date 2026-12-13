package ma.emsi.ecosense.alert.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publie alert.raised et alert.acknowledged sur ecosense.events, APRÈS le commit de la transaction qui a créé
 * ou acquitté l'alerte (jamais d'événement pour une alerte annulée par un rollback). Messages persistants.
 * Un broker injoignable est journalisé sans faire échouer l'opération déjà validée.
 */
@Component
public class AlertEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(AlertEventPublisher.class);

    private final RabbitTemplate rabbit;
    private final boolean enabled;

    public AlertEventPublisher(RabbitTemplate rabbit, @Value("${ecosense.events.enabled:true}") boolean enabled) {
        this.rabbit = rabbit;
        this.enabled = enabled;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alerteCreee(AlertEvents.AlerteCreee e) {
        publier(Events.ALERT_RAISED, e.traceId(), e.alerte());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alerteAcquittee(AlertEvents.AlerteAcquittee e) {
        publier(Events.ALERT_ACKNOWLEDGED, e.traceId(), e.alerte());
    }

    void publier(String type, String traceId, Object payload) {
        if (!enabled) return;
        EventEnvelope<Object> env = EventEnvelope.of(type, Events.SOURCE, traceId, payload);
        try {
            rabbit.convertAndSend(Events.EXCHANGE, type, env, m -> {
                m.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                m.getMessageProperties().setMessageId(env.eventId().toString());
                m.getMessageProperties().setHeader(TraceContext.HEADER, traceId);
                return m;
            });
        } catch (AmqpException ex) {
            log.error("Événement {} {} non publié (broker injoignable) : {}", type, env.eventId(), ex.getMessage());
        }
    }
}

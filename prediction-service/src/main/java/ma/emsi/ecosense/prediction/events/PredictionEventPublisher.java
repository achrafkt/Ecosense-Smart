package ma.emsi.ecosense.prediction.events;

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
 * Publie prediction.created et prediction.batch.completed sur ecosense.events APRÈS le commit des prévisions
 * (le service d'alerte les relit aussitôt par HTTP). Messages persistants ; un broker injoignable est journalisé
 * sans faire échouer la requête dont les prévisions sont déjà enregistrées.
 */
@Component
public class PredictionEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(PredictionEventPublisher.class);

    private final RabbitTemplate rabbit;
    private final boolean enabled;

    public PredictionEventPublisher(RabbitTemplate rabbit, @Value("${ecosense.events.enabled:true}") boolean enabled) {
        this.rabbit = rabbit;
        this.enabled = enabled;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void previsionCreee(PredictionEvents.PrevisionCreee e) {
        publier(Events.PREDICTION_CREATED, e.traceId(), new PredictionEvents.PredictionCreated(e.previsionId(),
                e.capteurCode(), e.modele(), e.dateEmission(), e.latenceTotaleMs()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void lotTermine(PredictionEvents.LotTermine e) {
        publier(Events.PREDICTION_BATCH_COMPLETED, e.traceId(), new PredictionEvents.PredictionBatchCompleted(
                e.capteurCode(), e.modele(), e.debut(), e.fin(), e.nbPrevisions()));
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
            log.debug("{} {} publié", type, env.eventId());
        } catch (AmqpException ex) {
            log.error("Événement {} {} non publié (broker injoignable) : {}", type, env.eventId(), ex.getMessage());
        }
    }
}

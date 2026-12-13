package ma.emsi.ecosense.alert.events;

import ma.emsi.ecosense.alert.dto.EvaluationResultDto;
import ma.emsi.ecosense.alert.service.AlertService;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import java.sql.SQLException;
import java.util.function.Supplier;

/**
 * Consommateurs d'environment-alert-service : réutilisent l'évaluation (observation.validated) et la
 * réévaluation (prediction.batch.completed) existantes. Une exception non gérée déclenche les tentatives
 * (RabbitConfig) puis le rejet vers la DLQ.
 * <p>
 * Idempotence : un message rejoué ne recrée pas d'alerte (contrôle d'existence + contrainte uk_alerte).
 * Si deux traitements concurrents insèrent la même alerte, la violation d'unicité n'est pas une erreur :
 * le traitement est rejoué une fois (les alertes déjà présentes sont alors ignorées), puis le message est
 * acquitté.
 */
@Component
public class AlertEventListener {

    private static final Logger log = LoggerFactory.getLogger(AlertEventListener.class);

    private final AlertService service;

    public AlertEventListener(AlertService service) {
        this.service = service;
    }

    @RabbitListener(id = "observations", queues = Events.Q_OBSERVATIONS)
    public void observationsValidees(EventEnvelope<Payloads.ObservationValidated> e) {
        Payloads.ObservationValidated p = payload(e);
        if (p.observations() == null) throw new IllegalArgumentException("observations absentes : " + e.eventId());
        EvaluationResultDto r = traiter(e, () -> service.evaluer(p.observations()));
        log.info("{} {} (import {}, {} mesures) : {} alerte(s) créée(s)", e.type(), e.eventId(), p.importId(),
                r.mesuresEvaluees(), r.alertesCreees());
    }

    @RabbitListener(id = "predictions", queues = Events.Q_PREDICTIONS)
    public void lotDePrevisionsTermine(EventEnvelope<Payloads.PredictionBatchCompleted> e) {
        Payloads.PredictionBatchCompleted p = payload(e);
        if (p.capteurCode() == null || p.debut() == null || p.fin() == null) {
            throw new IllegalArgumentException("lot incomplet : " + e.eventId());
        }
        if (!"GRU".equalsIgnoreCase(p.modele())) {   // les règles d'écart portent sur les prévisions GRU
            log.info("{} {} : modèle {}, pas de réévaluation", e.type(), e.eventId(), p.modele());
            return;
        }
        // les prévisions émises de debut à fin visent, à 1 h, les instants debut+1 h à fin+1 h
        EvaluationResultDto r = traiter(e, () -> service.reevaluer(p.capteurCode(), p.debut().plusHours(1),
                p.fin().plusHours(1)));
        log.info("{} {} ({} prévisions) : {} mesures réévaluées, {} alerte(s) créée(s)", e.type(), e.eventId(),
                p.nbPrevisions(), r.mesuresEvaluees(), r.alertesCreees());
    }

    private static <T> T payload(EventEnvelope<T> e) {
        if (e == null || e.payload() == null) throw new IllegalArgumentException("enveloppe sans payload");
        return e.payload();
    }

    private EvaluationResultDto traiter(EventEnvelope<?> e, Supplier<EvaluationResultDto> action) {
        TraceContext.set(e.traceId());
        try {
            try {
                return action.get();
            } catch (DataIntegrityViolationException ex) {
                if (!violationUnicite(ex)) throw ex;
                log.info("{} {} : alerte déjà enregistrée par un traitement concurrent, nouvel essai", e.type(),
                        e.eventId());
            }
            try {
                return action.get();
            } catch (DataIntegrityViolationException ex) {
                if (!violationUnicite(ex)) throw ex;
                log.info("{} {} : doublon ignoré (idempotence)", e.type(), e.eventId());
                return new EvaluationResultDto(0, 0, 0);
            }
        } finally {
            TraceContext.clear();
        }
    }

    /** Violation de contrainte d'unicité (uk_alerte ; SQLState 23505 sous PostgreSQL et H2). */
    static boolean violationUnicite(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause()) {
            if (c instanceof ConstraintViolationException cve
                    && (cve.getKind() == ConstraintViolationException.ConstraintKind.UNIQUE
                    || "23505".equals(cve.getSQLState()))) return true;
            if (c instanceof SQLException sql && "23505".equals(sql.getSQLState())) return true;
        }
        return false;
    }
}

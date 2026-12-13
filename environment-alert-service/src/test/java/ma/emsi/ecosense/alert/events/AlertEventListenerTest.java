package ma.emsi.ecosense.alert.events;

import ma.emsi.ecosense.alert.dto.EvaluationResultDto;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import ma.emsi.ecosense.alert.service.AlertService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Consommateurs, sans broker (AlertService simulé). */
class AlertEventListenerTest {

    private final AlertService service = mock(AlertService.class);
    private final AlertEventListener listener = new AlertEventListener(service);

    private static final List<ObservationDto> MESURES = List.of(new ObservationDto(1L, "JENA-01",
            LocalDateTime.of(2016, 7, 1, 15, 0), 990.0, 38.5, 40.0, 2.0, true));

    private static EventEnvelope<Payloads.ObservationValidated> obs() {
        return EventEnvelope.of(Events.OBSERVATION_VALIDATED, "observation-service", "t-1",
                new Payloads.ObservationValidated("JENA-01", 7L, MESURES));
    }

    private static EventEnvelope<Payloads.PredictionBatchCompleted> lot(String modele) {
        return EventEnvelope.of(Events.PREDICTION_BATCH_COMPLETED, "prediction-service", "t-2",
                new Payloads.PredictionBatchCompleted("JENA-01", modele, LocalDateTime.of(2016, 6, 3, 23, 0),
                        LocalDateTime.of(2016, 6, 4, 1, 0), 3));
    }

    private static DataIntegrityViolationException doublon() {
        return new DataIntegrityViolationException("uk_alerte", new ConstraintViolationException("duplicate",
                new SQLException("duplicate key", "23505"), "uk_alerte"));
    }

    @Test
    void observationValidee_evalueLesMesures() {
        when(service.evaluer(MESURES)).thenReturn(new EvaluationResultDto(1, 0, 1));
        listener.observationsValidees(obs());
        verify(service).evaluer(MESURES);
    }

    @Test
    void violationDUnicite_rejoueeUneFois_puisIgnoree() {
        when(service.evaluer(any())).thenThrow(doublon()).thenReturn(new EvaluationResultDto(1, 0, 0));
        listener.observationsValidees(obs());                       // pas d'exception : message acquitté
        verify(service, times(2)).evaluer(MESURES);

        reset(service);
        when(service.evaluer(any())).thenThrow(doublon());
        listener.observationsValidees(obs());                       // toujours en doublon : ignoré
        verify(service, times(2)).evaluer(MESURES);
    }

    @Test
    void autreErreur_propagee_pourLesTentativesEtLaDlq() {
        when(service.evaluer(any())).thenThrow(new DataIntegrityViolationException("not null",
                new SQLException("null value", "23502")));
        assertThatThrownBy(() -> listener.observationsValidees(obs())).isInstanceOf(DataIntegrityViolationException.class);
        verify(service, times(1)).evaluer(any());

        assertThatThrownBy(() -> listener.observationsValidees(EventEnvelope.of(Events.OBSERVATION_VALIDATED,
                "x", "t", null))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void lotGRU_reevalueLesInstantsVises_lotTransformerIgnore() {
        when(service.reevaluer(any(), any(), any())).thenReturn(new EvaluationResultDto(3, 12, 1));
        listener.lotDePrevisionsTermine(lot("GRU"));
        verify(service).reevaluer("JENA-01", LocalDateTime.of(2016, 6, 4, 0, 0), LocalDateTime.of(2016, 6, 4, 2, 0));

        listener.lotDePrevisionsTermine(lot("TRANSFORMER"));
        verifyNoMoreInteractions(service);
    }

    @Test
    void detectionDesViolationsDUnicite() {
        assertThat(AlertEventListener.violationUnicite(doublon())).isTrue();
        assertThat(AlertEventListener.violationUnicite(new RuntimeException(new SQLException("x", "23505")))).isTrue();
        assertThat(AlertEventListener.violationUnicite(new RuntimeException("autre"))).isFalse();
    }
}

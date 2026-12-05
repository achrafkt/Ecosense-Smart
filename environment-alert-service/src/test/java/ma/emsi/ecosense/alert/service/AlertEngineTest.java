package ma.emsi.ecosense.alert.service;

import ma.emsi.ecosense.alert.domain.*;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import ma.emsi.ecosense.alert.dto.PredictionValueDto;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AlertEngineTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2016, 3, 1, 12, 0);
    private final AlertEngine engine = new AlertEngine();

    private static ObservationDto obs(long id, LocalDateTime ts, Double temperature) {
        return new ObservationDto(id, "JENA-01", ts, 990.0, temperature, 70.0, 2.0, true);
    }

    private static RegleAlerte seuil(Double min, Double max) {
        return new RegleAlerte(Variable.TEMPERATURE, TypeRegle.DEPASSEMENT_SEUIL, null, min, max, null, "test");
    }

    private static RegleAlerte ecart(double lo, double hi) {
        return new RegleAlerte(Variable.TEMPERATURE, TypeRegle.ECART_PREVISION, 1, lo, hi, null, "test");
    }

    private static Map<AlertEngine.Key, PredictionValueDto> prevision(LocalDateTime ts, double v) {
        return Map.of(new AlertEngine.Key(ts, Variable.TEMPERATURE, 1),
                new PredictionValueDto(7L, ts, Variable.TEMPERATURE, 1, v));
    }

    @Test
    void depassementDeSeuil() {
        List<Alerte> a = engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, 40.0), obs(2, T0.plusHours(1), 20.0)),
                Map.of(), List.of(seuil(-15.0, 35.0)));
        assertEquals(1, a.size());
        assertEquals(TypeRegle.DEPASSEMENT_SEUIL, a.get(0).getType());
        assertEquals(Severite.AVERTISSEMENT, a.get(0).getSeverite());
        assertEquals(1L, a.get(0).getObservationId());
    }

    @Test
    void ecartALaPrevision_severiteSelonLeDepassement() {
        RegleAlerte r = ecart(-1.5, 1.5);
        assertTrue(engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, 11.0)), prevision(T0, 10.0), List.of(r)).isEmpty());

        Alerte faible = engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, 13.0)), prevision(T0, 10.0), List.of(r)).get(0);
        assertEquals(Severite.AVERTISSEMENT, faible.getSeverite());
        assertEquals(3.0, faible.getEcart(), 1e-9);
        assertEquals(7L, faible.getPrevisionId());

        Alerte forte = engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, 20.0)), prevision(T0, 10.0), List.of(r)).get(0);
        assertEquals(Severite.CRITIQUE, forte.getSeverite());
    }

    @Test
    void sansPrevision_pasDAlerteDEcart() {
        assertTrue(engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, 50.0)), Map.of(), List.of(ecart(-1, 1))).isEmpty());
    }

    @Test
    void capteurFige_uneAlerteParEpisode_avecContexte() {
        RegleAlerte fige = new RegleAlerte(Variable.TEMPERATURE, TypeRegle.CAPTEUR_FIGE, null, null, null, 6, "test");
        List<ObservationDto> contexte = new ArrayList<>(), lot = new ArrayList<>();
        for (int h = 0; h < 3; h++) contexte.add(obs(h, T0.plusHours(h), 5.0));
        for (int h = 3; h < 9; h++) lot.add(obs(h, T0.plusHours(h), 5.0));
        List<Alerte> a = engine.evaluer("JENA-01", contexte, lot, Map.of(), List.of(fige));
        assertEquals(1, a.size());
        assertEquals(T0.plusHours(5), a.get(0).getHorodatage());
    }

    @Test
    void capteurFige_unTrouRemetLeCompteurAZero() {
        RegleAlerte fige = new RegleAlerte(Variable.TEMPERATURE, TypeRegle.CAPTEUR_FIGE, null, null, null, 6, "test");
        List<ObservationDto> lot = new ArrayList<>();
        for (int h = 0; h < 4; h++) lot.add(obs(h, T0.plusHours(h), 5.0));
        for (int h = 5; h < 8; h++) lot.add(obs(h, T0.plusHours(h), 5.0));   // trou à h = 4
        assertTrue(engine.evaluer("JENA-01", List.of(), lot, Map.of(), List.of(fige)).isEmpty());
    }

    @Test
    void valeurManquante_ignoree() {
        assertTrue(engine.evaluer("JENA-01", List.of(), List.of(obs(1, T0, null)), Map.of(),
                List.of(seuil(-15.0, 35.0))).isEmpty());
    }
}

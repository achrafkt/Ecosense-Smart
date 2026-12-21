package ma.emsi.ecosense.prediction.service;

import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.ObservationClient;
import ma.emsi.ecosense.prediction.domain.*;
import ma.emsi.ecosense.prediction.dto.*;
import ma.emsi.ecosense.prediction.events.PredictionEvents;
import ma.emsi.ecosense.prediction.events.TraceContext;
import ma.emsi.ecosense.prediction.repository.PrevisionRepository;
import ma.emsi.ecosense.prediction.repository.ValeurPrevueRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
public class PredictionService {

    private static final Logger log = LoggerFactory.getLogger(PredictionService.class);
    public static final int FENETRE_H = 72;

    private final PrevisionRepository previsions;
    private final ValeurPrevueRepository valeurs;
    private final ObservationClient observations;
    private final AiClient ai;
    private final ApplicationEventPublisher evenements;
    private final int lotMaxHeures;
    private final TransactionTemplate tx;
    private final JdbcTemplate jdbc;
    private final MeterRegistry metriques;

    /** Durée de bout en bout côté service (lecture des mesures + ai-inference), par modèle et source (DEMANDE, LOT). */
    public static final String METRIQUE_LATENCE = "ecosense.prediction.latency";
    /** Prévisions archivées (une par heure d'émission), par modèle et source (Prometheus : ecosense_predictions_archived_total). */
    public static final String METRIQUE_ARCHIVEES = "ecosense.predictions.archived";

    public PredictionService(PrevisionRepository previsions, ValeurPrevueRepository valeurs,
                             ObservationClient observations, AiClient ai, ApplicationEventPublisher evenements,
                             @Value("${ecosense.batch.max-hours:10000}") int lotMaxHeures,
                             PlatformTransactionManager txManager, JdbcTemplate jdbc, MeterRegistry metriques) {
        this.previsions = previsions;
        this.valeurs = valeurs;
        this.observations = observations;
        this.ai = ai;
        this.evenements = evenements;
        this.lotMaxHeures = lotMaxHeures;
        this.tx = new TransactionTemplate(txManager);
        this.jdbc = jdbc;
        this.metriques = metriques;
    }

    private void mesurer(ModeleIA modele, SourcePrevision source, double dureeMs, int nbPrevisions) {
        Timer.builder(METRIQUE_LATENCE).description("Latence d'une prévision (service, bout en bout)")
                .tag("modele", modele.name()).tag("source", source.name())
                .publishPercentileHistogram().minimumExpectedValue(Duration.ofMillis(1))
                .maximumExpectedValue(Duration.ofMinutes(2))
                .register(metriques).record(Duration.ofNanos(Math.round(dureeMs * 1e6)));
        Counter.builder(METRIQUE_ARCHIVEES).description("Prévisions archivées").tag("modele", modele.name())
                .tag("source", source.name()).register(metriques).increment(nbPrevisions);
    }

    /**
     * Met à jour les statistiques PostgreSQL après un lot : sur des tables tout juste remplies (base neuve),
     * l'autoanalyze n'est pas encore passé et la lecture des valeurs prévues par le service d'alerte
     * prend un plan en boucle imbriquée (~110 s au lieu de ~0,1 s). Sans effet bloquant si la base ne le gère pas.
     */
    private void analyserTables() {
        try {
            jdbc.execute("ANALYZE prevision");
            jdbc.execute("ANALYZE valeur_prevue");
        } catch (RuntimeException e) {
            log.debug("ANALYZE ignoré : {}", e.getMessage());
        }
    }

    /** Une prévision à partir des 72 dernières heures (se terminant à req.fin, ou à la dernière mesure). */
    @Transactional
    public PrevisionDto predire(PredictionRequestDto req) {
        String capteur = req.capteurCode() == null ? "JENA-01" : req.capteurCode();
        ModeleIA modele = req.modele() == null ? ModeleIA.GRU : req.modele();
        long t0 = System.nanoTime();
        List<ObservationDto> fenetre = observations.fenetre(capteur, FENETRE_H, req.fin());
        if (fenetre.size() < FENETRE_H) {
            throw new InputRejectedException("historique insuffisant : " + FENETRE_H + " mesures horaires requises, "
                    + fenetre.size() + " disponibles");
        }
        AiDtos.PredictResponse r = ai.predict(new AiDtos.PredictRequest(modele.code(), fenetre));
        double totalMs = (System.nanoTime() - t0) / 1e6;

        previsions.deleteValeurs(capteur, modele, r.issuedAt(), r.issuedAt());
        previsions.deletePrevisions(capteur, modele, r.issuedAt(), r.issuedAt());
        Prevision p = new Prevision(capteur, modele, r.issuedAt(), SourcePrevision.DEMANDE,
                r.latencyMs() == null ? null : r.latencyMs().get("model"), totalMs);
        r.predictions().forEach(v -> p.ajouter(Variable.valueOf(v.variableCode()), v.horizonH(), v.targetTime(), v.value()));
        Prevision saved = previsions.save(p);
        mesurer(modele, SourcePrevision.DEMANDE, totalMs, 1);
        // relayé vers RabbitMQ (prediction.created) après commit par PredictionEventPublisher
        evenements.publishEvent(new PredictionEvents.PrevisionCreee(saved.getId(), capteur, modele.name(),
                r.issuedAt(), totalMs, TraceContext.current()));
        log.info("Prévision {} {} émise à {} : {} ms de bout en bout", capteur, modele, r.issuedAt(), Math.round(totalMs));
        return PrevisionDto.from(saved, true);
    }

    /**
     * Calcule une prévision par heure d'émission de [debut, fin] (remplace les prévisions existantes de la période).
     * Si reevaluer, publie prediction.batch.completed APRÈS le commit de la transaction : environment-alert-service
     * réévalue alors de façon asynchrone les instants visés à 1 h (il relit les prévisions par
     * GET /api/predictions/values, d'où la publication après commit). La réponse n'attend pas cette réévaluation.
     */
    public BatchResultDto lot(String capteur, ModeleIA modele, LocalDateTime debut, LocalDateTime fin, boolean reevaluer) {
        if (debut.isAfter(fin)) throw new IllegalArgumentException("debut doit précéder fin");
        if (java.time.Duration.between(debut, fin).toHours() > lotMaxHeures) {
            throw new IllegalArgumentException("période limitée à " + lotMaxHeures + " heures");
        }
        long t0 = System.nanoTime();
        List<ObservationDto> serie = observations.intervalle(capteur, debut.minusHours(FENETRE_H - 1L), fin);
        if (serie.size() < FENETRE_H) {
            throw new InputRejectedException("historique insuffisant sur la période : " + serie.size() + " mesures");
        }
        AiDtos.BatchResponse r = ai.batch(new AiDtos.BatchRequest(modele.code(), serie, debut, fin));

        Double latModele = r.latencyMs() == null ? null : r.latencyMs().get("model");
        double parPrevision = latModele == null || r.forecastsCount() == 0 ? 0 : latModele / r.forecastsCount();
        List<Prevision> batch = new ArrayList<>(r.forecasts().size());
        for (AiDtos.Forecast f : r.forecasts()) {
            Prevision p = new Prevision(capteur, modele, f.issuedAt(), SourcePrevision.LOT, parPrevision, null);
            f.predictions().forEach(v -> p.ajouter(Variable.valueOf(v.variableCode()), v.horizonH(), v.targetTime(), v.value()));
            batch.add(p);
        }
        String traceId = TraceContext.current();
        tx.executeWithoutResult(s -> {
            previsions.deleteValeurs(capteur, modele, debut, fin);
            previsions.deletePrevisions(capteur, modele, debut, fin);
            previsions.saveAll(batch);
            if (reevaluer) {   // prediction.batch.completed, publié après commit par PredictionEventPublisher
                evenements.publishEvent(new PredictionEvents.LotTermine(capteur, modele.name(), debut, fin,
                        r.forecastsCount(), traceId));
            }
        });
        analyserTables();
        double totalMs = (System.nanoTime() - t0) / 1e6;
        mesurer(modele, SourcePrevision.LOT, totalMs, r.forecastsCount());
        log.info("Lot {} {} [{} ; {}] : {} prévisions, {} fenêtres ignorées, {} ms", capteur, modele, debut, fin,
                r.forecastsCount(), r.skipped(), Math.round(totalMs));

        // la réévaluation (règles d'écart, prévisions GRU) se fait côté environment-alert-service, sans attente ici
        Map<String, Object> reeval = reevaluer && modele == ModeleIA.GRU ? Map.of("mode", "asynchrone") : null;
        return new BatchResultDto(capteur, modele, debut, fin, r.windows(), r.forecastsCount(), r.skipped(),
                latModele, totalMs, reeval);
    }

    @Transactional(readOnly = true)
    public PrevisionDto get(Long id) {
        return previsions.findById(id).map(p -> PrevisionDto.from(p, true))
                .orElseThrow(() -> new NotFoundException("Prévision " + id + " introuvable"));
    }

    @Transactional(readOnly = true)
    public List<PrevisionDto> lister(String capteur, ModeleIA modele, int limite) {
        PageRequest page = PageRequest.of(0, Math.max(1, Math.min(limite, 1000)));
        List<Prevision> l = modele == null ? previsions.findByCapteurCodeOrderByDateEmissionDesc(capteur, page)
                : previsions.findByCapteurCodeAndModeleOrderByDateEmissionDesc(capteur, modele, page);
        return l.stream().map(p -> PrevisionDto.from(p, false)).toList();
    }

    /** Valeurs prévues dont l'instant cible est dans [debut, fin], pour un horizon (contrat du service d'alerte). */
    @Transactional(readOnly = true)
    public List<PredictionValueDto> valeurs(String capteur, ModeleIA modele, int horizon, LocalDateTime debut,
                                            LocalDateTime fin) {
        return valeurs.valeurs(capteur, modele, horizon, debut, fin).stream()
                .map(v -> new PredictionValueDto(v.getPrevision().getId(), v.getCible(), v.getVariable(),
                        v.getHorizonH(), v.getValeur()))
                .toList();
    }
}

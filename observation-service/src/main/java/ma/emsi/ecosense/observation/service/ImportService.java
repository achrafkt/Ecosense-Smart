package ma.emsi.ecosense.observation.service;

import ma.emsi.ecosense.observation.csv.CsvObservationParser;
import ma.emsi.ecosense.observation.csv.ParsedRow;
import ma.emsi.ecosense.observation.domain.Capteur;
import ma.emsi.ecosense.observation.domain.ImportBatch;
import ma.emsi.ecosense.observation.domain.Observation;
import ma.emsi.ecosense.observation.dto.ImportReportDto;
import ma.emsi.ecosense.observation.dto.ObservationDto;
import ma.emsi.ecosense.observation.events.ObservationEvents;
import ma.emsi.ecosense.observation.events.TraceContext;
import ma.emsi.ecosense.observation.repository.CapteurRepository;
import ma.emsi.ecosense.observation.repository.ImportBatchRepository;
import ma.emsi.ecosense.observation.repository.ObservationRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);
    private static final int MAX_ERREURS = 20;

    private final CapteurRepository capteurs;
    private final ObservationRepository observations;
    private final ImportBatchRepository imports;
    private final ApplicationEventPublisher evenements;
    private final CsvObservationParser parser = new CsvObservationParser();
    private final MeterRegistry metriques;

    /** Lignes importées par statut : valide, incomplete (stockée, valeur manquante), rejetee, doublon. */
    public static final String METRIQUE_IMPORT = "ecosense.observations.imported";

    public ImportService(CapteurRepository capteurs, ObservationRepository observations, ImportBatchRepository imports,
                         ApplicationEventPublisher evenements, MeterRegistry metriques) {
        this.capteurs = capteurs;
        this.observations = observations;
        this.imports = imports;
        this.evenements = evenements;
        this.metriques = metriques;
        for (String statut : List.of("valide", "incomplete", "rejetee", "doublon")) compteur(statut);   // séries à 0
    }

    private Counter compteur(String statut) {
        return Counter.builder(METRIQUE_IMPORT).description("Lignes de mesures importées, par statut")
                .tag("statut", statut).register(metriques);   // Prometheus : ecosense_observations_imported_total
    }

    @Transactional
    public ImportResult importCsv(InputStream in, String nomFichier, String capteurCode) throws IOException {
        List<ParsedRow> rows = parser.parse(in);
        Capteur capteur = capteurs.findByCode(capteurCode)
                .orElseGet(() -> capteurs.save(new Capteur(capteurCode, capteurCode, null)));
        ImportBatch batch = imports.save(new ImportBatch(nomFichier, capteurCode));

        Set<LocalDateTime> existants = new HashSet<>();
        rows.stream().filter(r -> r.mesure() != null).map(r -> r.mesure().horodatage())
                .reduce((a, b) -> a.isBefore(b) ? a : b)
                .ifPresent(min -> {
                    LocalDateTime max = rows.stream().filter(r -> r.mesure() != null)
                            .map(r -> r.mesure().horodatage()).max(Comparator.naturalOrder()).orElse(min);
                    existants.addAll(observations.findHorodatages(capteur, min, max));
                });

        List<Observation> aStocker = new ArrayList<>();
        List<String> erreurs = new ArrayList<>();
        Set<LocalDateTime> vus = new HashSet<>();
        int valides = 0, incompletes = 0, rejetees = 0, doublons = 0;

        for (ParsedRow r : rows) {
            if (r.statut() == ParsedRow.Statut.REJETEE) {
                rejetees++;
                if (erreurs.size() < MAX_ERREURS) erreurs.add("ligne " + r.ligne() + " : " + r.message());
                continue;
            }
            LocalDateTime ts = r.mesure().horodatage();
            if (existants.contains(ts) || !vus.add(ts)) {
                doublons++;
                continue;
            }
            aStocker.add(new Observation(capteur, batch, r.mesure()));
            if (r.statut() == ParsedRow.Statut.VALIDE) valides++;
            else incompletes++;
        }

        List<Observation> sauvees = observations.saveAll(aStocker);
        batch.setBilan(rows.size(), valides + incompletes, incompletes, rejetees, doublons);
        compteur("valide").increment(valides);
        compteur("incomplete").increment(incompletes);
        compteur("rejetee").increment(rejetees);
        compteur("doublon").increment(doublons);
        log.info("Import {} ({}) : {} lignes, {} stockées dont {} incomplètes, {} rejetées, {} doublons",
                nomFichier, capteurCode, rows.size(), valides + incompletes, incompletes, rejetees, doublons);

        List<ObservationDto> mesuresValides = sauvees.stream().filter(Observation::isValide)
                .sorted(Comparator.comparing(Observation::getHorodatage)).map(ObservationDto::from).toList();
        // relayé vers RabbitMQ (observation.validated, paquets de 500) après commit par ObservationEventPublisher
        evenements.publishEvent(new ObservationEvents.ImportValide(capteurCode, batch.getId(), mesuresValides,
                TraceContext.current()));
        return new ImportResult(ImportReportDto.from(batch, erreurs), mesuresValides);
    }
}

package ma.emsi.ecosense.alert.service;

import jakarta.persistence.criteria.Predicate;
import ma.emsi.ecosense.alert.client.ObservationClient;
import ma.emsi.ecosense.alert.client.PredictionClient;
import ma.emsi.ecosense.alert.domain.*;
import ma.emsi.ecosense.alert.dto.*;
import ma.emsi.ecosense.alert.events.AlertEvents;
import ma.emsi.ecosense.alert.events.TraceContext;
import ma.emsi.ecosense.alert.repository.AlerteRepository;
import ma.emsi.ecosense.alert.repository.RegleAlerteRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final AlerteRepository alertes;
    private final RegleAlerteRepository regles;
    private final ObservationClient observations;
    private final PredictionClient predictions;
    private final ApplicationEventPublisher evenements;
    private final AlertEngine engine = new AlertEngine();

    public AlertService(AlerteRepository alertes, RegleAlerteRepository regles,
                        ObservationClient observations, PredictionClient predictions,
                        ApplicationEventPublisher evenements) {
        this.alertes = alertes;
        this.regles = regles;
        this.observations = observations;
        this.predictions = predictions;
        this.evenements = evenements;
    }

    /** Évaluation des mesures validées par observation-service (événement observation.validated ou REST interne). */
    @Transactional
    public EvaluationResultDto evaluer(List<ObservationDto> mesures) {
        int evaluees = 0, prevues = 0, creees = 0;
        Map<String, List<ObservationDto>> parCapteur = mesures.stream()
                .filter(o -> o.capteurCode() != null && o.horodatage() != null)
                .collect(Collectors.groupingBy(ObservationDto::capteurCode));
        List<RegleAlerte> actives = regles.findByActiveTrue();
        for (var e : parCapteur.entrySet()) {
            List<ObservationDto> lot = new ArrayList<>(e.getValue());
            lot.sort(Comparator.comparing(ObservationDto::horodatage));
            LocalDateTime debut = lot.get(0).horodatage(), fin = lot.get(lot.size() - 1).horodatage();
            int ctx = contexteH(actives);
            List<ObservationDto> contexte = ctx > 0
                    ? observations.intervalle(e.getKey(), debut.minusHours(ctx), debut.minusHours(1))
                    : List.of();
            Map<AlertEngine.Key, PredictionValueDto> prev = previsions(e.getKey(), debut, fin, actives);
            evaluees += lot.size();
            prevues += prev.size();
            creees += enregistrer(engine.evaluer(e.getKey(), contexte, lot, prev, actives));
        }
        return new EvaluationResultDto(evaluees, prevues, creees);
    }

    /** Réévaluation d'un intervalle : relit mesures et prévisions (utile après un calcul de prévisions en lot). */
    @Transactional
    public EvaluationResultDto reevaluer(String capteurCode, LocalDateTime debut, LocalDateTime fin) {
        if (debut.isAfter(fin)) throw new IllegalArgumentException("debut doit précéder fin");
        List<RegleAlerte> actives = regles.findByActiveTrue();
        int ctx = contexteH(actives);
        List<ObservationDto> serie = observations.intervalle(capteurCode, debut.minusHours(ctx), fin);
        List<ObservationDto> contexte = serie.stream().filter(o -> o.horodatage().isBefore(debut)).toList();
        List<ObservationDto> lot = serie.stream().filter(o -> !o.horodatage().isBefore(debut)).toList();
        Map<AlertEngine.Key, PredictionValueDto> prev = previsions(capteurCode, debut, fin, actives);
        int creees = enregistrer(engine.evaluer(capteurCode, contexte, lot, prev, actives));
        return new EvaluationResultDto(lot.size(), prev.size(), creees);
    }

    private static int contexteH(List<RegleAlerte> actives) {
        return actives.stream().filter(r -> r.getType() == TypeRegle.CAPTEUR_FIGE && r.getDureeH() != null)
                .mapToInt(r -> r.getDureeH() - 1).max().orElse(0);
    }

    private Map<AlertEngine.Key, PredictionValueDto> previsions(String capteurCode, LocalDateTime debut,
                                                                 LocalDateTime fin, List<RegleAlerte> actives) {
        Set<Integer> horizons = actives.stream().filter(r -> r.getType() == TypeRegle.ECART_PREVISION)
                .map(r -> r.getHorizonH() == null ? 1 : r.getHorizonH()).collect(Collectors.toSet());
        Map<AlertEngine.Key, PredictionValueDto> map = new HashMap<>();
        for (int h : horizons) {
            List<PredictionValueDto> valeurs;
            try {
                valeurs = predictions.valeurs(capteurCode, debut, fin, h);
            } catch (PredictionClient.PrevisionsIndisponiblesException e) {
                // mode dégradé : les règles PLAGE_PHYSIQUE, DEPASSEMENT_SEUIL et CAPTEUR_FIGE restent appliquées
                log.warn("Prévisions indisponibles, règle ECART omise ({} [{} ; {}], horizon {} h) : {}",
                        capteurCode, debut, fin, h, e.getMessage());
                return Map.of();
            }
            for (PredictionValueDto p : valeurs) {
                if (p.cible() != null && p.variable() != null) {
                    map.put(new AlertEngine.Key(p.cible(), p.variable(), h), p);   // la plus récente l'emporte
                }
            }
        }
        return map;
    }

    private int enregistrer(List<Alerte> candidates) {
        int n = 0;
        String traceId = TraceContext.current();
        Set<String> vues = new HashSet<>();
        for (Alerte a : candidates) {
            String cle = a.getCapteurCode() + "|" + a.getHorodatage() + "|" + a.getVariable() + "|" + a.getType();
            if (!vues.add(cle) || alertes.existsByCapteurCodeAndHorodatageAndVariableAndType(
                    a.getCapteurCode(), a.getHorodatage(), a.getVariable(), a.getType())) continue;
            alertes.save(a);
            // relayé vers RabbitMQ (alert.raised) après commit par AlertEventPublisher
            evenements.publishEvent(new AlertEvents.AlerteCreee(AlerteDto.from(a), traceId));
            n++;
        }
        if (n > 0) log.info("{} alerte(s) créée(s)", n);
        return n;
    }

    @Transactional(readOnly = true)
    public List<AlerteDto> rechercher(StatutAlerte statut, String capteurCode, Variable variable, TypeRegle type,
                                      LocalDateTime debut, LocalDateTime fin, int limite) {
        Specification<Alerte> spec = (root, q, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (statut != null) p.add(cb.equal(root.get("statut"), statut));
            if (capteurCode != null) p.add(cb.equal(root.get("capteurCode"), capteurCode));
            if (variable != null) p.add(cb.equal(root.get("variable"), variable));
            if (type != null) p.add(cb.equal(root.get("type"), type));
            if (debut != null) p.add(cb.greaterThanOrEqualTo(root.get("horodatage"), debut));
            if (fin != null) p.add(cb.lessThanOrEqualTo(root.get("horodatage"), fin));
            return cb.and(p.toArray(Predicate[]::new));
        };
        int l = Math.max(1, Math.min(limite, 5000));
        return alertes.findAll(spec, PageRequest.of(0, l, Sort.by(Sort.Direction.DESC, "horodatage")))
                .map(AlerteDto::from).getContent();
    }

    @Transactional(readOnly = true)
    public AlerteDto get(Long id) {
        return alertes.findById(id).map(AlerteDto::from)
                .orElseThrow(() -> new NotFoundException("Alerte " + id + " introuvable"));
    }

    @Transactional
    public AlerteDto acquitter(Long id) {
        Alerte a = alertes.findById(id).orElseThrow(() -> new NotFoundException("Alerte " + id + " introuvable"));
        a.acquitter();
        AlerteDto dto = AlerteDto.from(a);
        evenements.publishEvent(new AlertEvents.AlerteAcquittee(dto, TraceContext.current()));   // alert.acknowledged
        return dto;
    }

    @Transactional(readOnly = true)
    public StatsDto stats() {
        return new StatsDto(alertes.count(), map(alertes.countByStatut()), map(alertes.countByType()),
                map(alertes.countBySeverite()), map(alertes.countByVariable()));
    }

    private static Map<String, Long> map(List<Object[]> rows) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (Object[] r : rows) m.put(String.valueOf(r[0]), (Long) r[1]);
        return m;
    }
}

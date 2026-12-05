package ma.emsi.ecosense.alert.service;

import ma.emsi.ecosense.alert.domain.*;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import ma.emsi.ecosense.alert.dto.PredictionValueDto;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Logique pure d'évaluation des règles (sans accès réseau ni base), testable unitairement.
 *
 * <ul>
 *   <li>PLAGE_PHYSIQUE : valeur hors [seuilMin, seuilMax] -> CRITIQUE ;</li>
 *   <li>DEPASSEMENT_SEUIL : valeur &lt; seuilMin ou &gt; seuilMax -> AVERTISSEMENT ;</li>
 *   <li>ECART_PREVISION : résidu r = mesure - prévision (horizon h) hors [seuilMin, seuilMax]
 *       -> AVERTISSEMENT, CRITIQUE si le dépassement excède la largeur de l'intervalle ;</li>
 *   <li>CAPTEUR_FIGE : dureeH valeurs horaires consécutives identiques -> une alerte par épisode.</li>
 * </ul>
 */
public class AlertEngine {

    public record Key(LocalDateTime cible, Variable variable, int horizon) {
    }

    /**
     * @param contexte mesures précédant le lot (servent seulement au calcul du capteur figé)
     * @param lot      mesures à évaluer
     */
    public List<Alerte> evaluer(String capteurCode, List<ObservationDto> contexte, List<ObservationDto> lot,
                                Map<Key, PredictionValueDto> previsions, List<RegleAlerte> regles) {
        List<Alerte> alertes = new ArrayList<>();
        Set<LocalDateTime> aEvaluer = new HashSet<>();
        lot.forEach(o -> aEvaluer.add(o.horodatage()));

        for (ObservationDto o : lot) {
            for (RegleAlerte r : regles) {
                Double x = r.getVariable().valeur(o);
                if (x == null) continue;
                switch (r.getType()) {
                    case PLAGE_PHYSIQUE -> {
                        if (horsBornes(x, r.getSeuilMin(), r.getSeuilMax())) {
                            alertes.add(alerte(capteurCode, o, r, Severite.CRITIQUE, x, null, null, null,
                                    "Valeur hors plage physique " + bornes(r) + " : " + fmt(x) + " " + r.getVariable().unite()
                                            + " (erreur d'unité ou de capteur probable)"));
                        }
                    }
                    case DEPASSEMENT_SEUIL -> {
                        if (horsBornes(x, r.getSeuilMin(), r.getSeuilMax())) {
                            alertes.add(alerte(capteurCode, o, r, Severite.AVERTISSEMENT, x, null, null, null,
                                    "Dépassement du seuil " + bornes(r) + " : " + fmt(x) + " " + r.getVariable().unite()));
                        }
                    }
                    case ECART_PREVISION -> {
                        int h = r.getHorizonH() == null ? 1 : r.getHorizonH();
                        PredictionValueDto p = previsions.get(new Key(o.horodatage(), r.getVariable(), h));
                        if (p == null || p.valeur() == null || r.getSeuilMin() == null || r.getSeuilMax() == null) break;
                        double res = x - p.valeur();
                        if (horsBornes(res, r.getSeuilMin(), r.getSeuilMax())) {
                            double largeur = r.getSeuilMax() - r.getSeuilMin();
                            double exces = res > r.getSeuilMax() ? res - r.getSeuilMax() : r.getSeuilMin() - res;
                            Severite s = exces > largeur ? Severite.CRITIQUE : Severite.AVERTISSEMENT;
                            alertes.add(alerte(capteurCode, o, r, s, x, p.valeur(), res, p.previsionId(),
                                    "Écart à la prévision à " + h + " h : mesure " + fmt(x) + ", prévue " + fmt(p.valeur())
                                            + ", écart " + fmt(res) + " " + r.getVariable().unite()
                                            + " hors de l'intervalle attendu " + bornes(r)));
                        }
                    }
                    case CAPTEUR_FIGE -> {
                        // traité ci-dessous sur la série complète
                    }
                }
            }
        }

        List<ObservationDto> serie = new ArrayList<>(contexte);
        serie.addAll(lot);
        serie.sort(Comparator.comparing(ObservationDto::horodatage));
        for (RegleAlerte r : regles) {
            if (r.getType() != TypeRegle.CAPTEUR_FIGE || r.getDureeH() == null || r.getDureeH() < 2) continue;
            LocalDateTime prevTs = null;
            Double prev = null;
            int run = 0;
            for (ObservationDto o : serie) {
                Double x = r.getVariable().valeur(o);
                boolean suite = prevTs != null && o.horodatage().equals(prevTs.plusHours(1));
                if (x == null) run = 0;
                else if (suite && x.equals(prev)) run++;
                else run = 1;
                if (run == r.getDureeH() && aEvaluer.contains(o.horodatage())) {
                    alertes.add(alerte(capteurCode, o, r, Severite.AVERTISSEMENT, x, null, null, null,
                            "Capteur figé : " + r.getDureeH() + " valeurs horaires identiques (" + fmt(x) + " "
                                    + r.getVariable().unite() + ")"));
                }
                prevTs = o.horodatage();
                prev = x;
            }
        }
        return alertes;
    }

    private static boolean horsBornes(double v, Double min, Double max) {
        return (min != null && v < min) || (max != null && v > max);
    }

    private static Alerte alerte(String capteurCode, ObservationDto o, RegleAlerte r, Severite s, Double mesure,
                                 Double prevue, Double ecart, Long previsionId, String message) {
        return new Alerte(capteurCode, o.horodatage(), r.getVariable(), r.getType(), s, o.id(), previsionId, r.getId(),
                mesure, prevue, ecart, message);
    }

    private static String bornes(RegleAlerte r) {
        return "[" + (r.getSeuilMin() == null ? "-∞" : fmt(r.getSeuilMin())) + " ; "
                + (r.getSeuilMax() == null ? "+∞" : fmt(r.getSeuilMax())) + "]";
    }

    private static String fmt(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }
}

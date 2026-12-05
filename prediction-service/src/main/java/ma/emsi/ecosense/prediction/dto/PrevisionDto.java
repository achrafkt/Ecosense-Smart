package ma.emsi.ecosense.prediction.dto;

import ma.emsi.ecosense.prediction.domain.*;

import java.time.LocalDateTime;
import java.util.List;

public record PrevisionDto(Long id, String capteurCode, ModeleIA modele, LocalDateTime dateEmission,
                           LocalDateTime dateCalcul, SourcePrevision source, Double latenceModeleMs,
                           Double latenceTotaleMs, List<Valeur> valeurs) {

    public record Valeur(Variable variable, int horizonH, LocalDateTime cible, double valeur) {
    }

    public static PrevisionDto from(Prevision p, boolean avecValeurs) {
        return new PrevisionDto(p.getId(), p.getCapteurCode(), p.getModele(), p.getDateEmission(), p.getDateCalcul(),
                p.getSource(), p.getLatenceModeleMs(), p.getLatenceTotaleMs(),
                avecValeurs ? p.getValeurs().stream()
                        .map(v -> new Valeur(v.getVariable(), v.getHorizonH(), v.getCible(), v.getValeur())).toList()
                        : null);
    }
}

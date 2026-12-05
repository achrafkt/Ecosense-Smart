package ma.emsi.ecosense.observation.csv;

import ma.emsi.ecosense.observation.domain.Measurement;

/** Résultat de la lecture d'une ligne du fichier. */
public record ParsedRow(long ligne, Measurement mesure, Statut statut, String message) {

    public enum Statut {
        /** Les dix grandeurs sont présentes et dans les plages. */
        VALIDE,
        /** Au moins une grandeur manquante : stockée avec valide = false. */
        INCOMPLETE,
        /** Horodatage illisible ou valeur hors plage : non stockée. */
        REJETEE
    }
}

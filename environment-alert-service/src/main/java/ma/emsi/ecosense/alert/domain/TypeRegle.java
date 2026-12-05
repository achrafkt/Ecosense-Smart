package ma.emsi.ecosense.alert.domain;

public enum TypeRegle {
    /** Valeur hors de la plage physique admissible (erreur d'unité ou de capteur). */
    PLAGE_PHYSIQUE,
    /** Dépassement d'un seuil fixe (ex. T > 35 °C). */
    DEPASSEMENT_SEUIL,
    /** Résidu mesure - prévision hors de [seuilMin, seuilMax] (calibré sur la validation). */
    ECART_PREVISION,
    /** Capteur figé : dureeH valeurs horaires consécutives identiques. */
    CAPTEUR_FIGE
}

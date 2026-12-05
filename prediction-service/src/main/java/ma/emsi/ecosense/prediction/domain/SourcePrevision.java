package ma.emsi.ecosense.prediction.domain;

public enum SourcePrevision {
    /** Demandée par un opérateur (POST /api/predictions). */
    DEMANDE,
    /** Calculée en lot sur une période (POST /api/predictions/batch). */
    LOT
}

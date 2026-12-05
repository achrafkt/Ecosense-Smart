package ma.emsi.ecosense.prediction.service;

/** Données refusées (historique insuffisant, heures manquantes, unités invalides) : HTTP 422. */
public class InputRejectedException extends RuntimeException {
    public InputRejectedException(String message) { super(message); }
}

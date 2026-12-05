package ma.emsi.ecosense.prediction.service;

/** Service dépendant injoignable ou en erreur : HTTP 503. */
public class UpstreamException extends RuntimeException {
    public UpstreamException(String message) { super(message); }
}

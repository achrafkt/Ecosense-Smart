package ma.emsi.ecosense.prediction.domain;

public enum ModeleIA {
    GRU("gru"), TRANSFORMER("transformer");

    private final String code;

    ModeleIA(String code) { this.code = code; }

    /** Nom du modèle côté ai-inference. */
    public String code() { return code; }
}

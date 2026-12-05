package ma.emsi.ecosense.alert.domain;

import ma.emsi.ecosense.alert.dto.ObservationDto;

import java.util.function.Function;

/** Les quatre variables prévues. jsonKey = nom de colonne dans alert_thresholds.json / preprocessing.json. */
public enum Variable {
    TEMPERATURE("T (degC)", "°C", ObservationDto::temperature),
    PRESSION("p (mbar)", "mbar", ObservationDto::pression),
    HUMIDITE("rh (%)", "%", ObservationDto::humidite),
    VENT("wv (m/s)", "m/s", ObservationDto::vitesseVent);

    private final String jsonKey;
    private final String unite;
    private final Function<ObservationDto, Double> extracteur;

    Variable(String jsonKey, String unite, Function<ObservationDto, Double> extracteur) {
        this.jsonKey = jsonKey;
        this.unite = unite;
        this.extracteur = extracteur;
    }

    public String jsonKey() { return jsonKey; }
    public String unite() { return unite; }
    public Double valeur(ObservationDto o) { return extracteur.apply(o); }
}

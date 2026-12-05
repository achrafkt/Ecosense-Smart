package ma.emsi.ecosense.observation.domain;

import java.time.LocalDateTime;
import java.util.stream.Stream;

/** Mesure horaire lue dans un fichier, avant persistance. */
public record Measurement(
        LocalDateTime horodatage,
        Double pression,
        Double temperature,
        Double humidite,
        Double vpMax,
        Double vpDef,
        Double humiditeSpecifique,
        Double densiteAir,
        Double vitesseVent,
        Double ventX,
        Double ventY) {

    /** Vrai si les dix grandeurs physiques sont présentes. */
    public boolean complete() {
        return Stream.of(pression, temperature, humidite, vpMax, vpDef, humiditeSpecifique,
                densiteAir, vitesseVent, ventX, ventY).allMatch(v -> v != null);
    }
}

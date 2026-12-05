package ma.emsi.ecosense.observation.csv;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Plages physiques admissibles (mêmes valeurs que physical_ranges de preprocessing.json).
 * Une valeur hors plage signale une erreur d'unité ou de capteur : la ligne est rejetée.
 */
public final class PhysicalRanges {

    public record Range(double min, double max) {
        public boolean contains(double v) {
            return v >= min && v <= max;
        }
    }

    public static final Map<String, Range> RANGES = new LinkedHashMap<>();

    static {
        RANGES.put("pression", new Range(900, 1060));
        RANGES.put("temperature", new Range(-40, 50));
        RANGES.put("humidite", new Range(0, 100));
        RANGES.put("vpMax", new Range(0, 100));
        RANGES.put("vpDef", new Range(0, 100));
        RANGES.put("humiditeSpecifique", new Range(0, 40));
        RANGES.put("densiteAir", new Range(1000, 1450));
        RANGES.put("vitesseVent", new Range(0, 60));
        RANGES.put("ventX", new Range(-60, 60));
        RANGES.put("ventY", new Range(-60, 60));
    }

    private PhysicalRanges() {
    }
}

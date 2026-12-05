package ma.emsi.ecosense.observation.csv;

import ma.emsi.ecosense.observation.domain.Measurement;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Lit un CSV de mesures horaires. Accepte les noms de colonnes de Jena Climate
 * ("p (mbar)", "T (degC)", ...) ou des noms en camelCase ("pression", "temperature", ...).
 * Séparateur "," ou ";" détecté sur l'en-tête. Colonnes inconnues ignorées.
 */
public class CsvObservationParser {

    private static final Map<String, String> ALIASES = new HashMap<>();

    static {
        alias("horodatage", "timestamp", "horodatage", "date time", "datetime", "date");
        alias("pression", "p (mbar)", "pression", "p");
        alias("temperature", "t (degc)", "temperature", "t");
        alias("humidite", "rh (%)", "humidite", "rh");
        alias("vpMax", "vpmax (mbar)", "vpmax");
        alias("vpDef", "vpdef (mbar)", "vpdef");
        alias("humiditeSpecifique", "sh (g/kg)", "humiditespecifique", "sh");
        alias("densiteAir", "rho (g/m**3)", "densiteair", "rho");
        alias("vitesseVent", "wv (m/s)", "vitessevent", "wv");
        alias("ventX", "wx", "ventx");
        alias("ventY", "wy", "venty");
        alias("directionVent", "wd (deg)", "directionvent", "wd");
    }

    private static final List<String> REQUIRED = List.of("horodatage", "pression", "temperature", "humidite",
            "vpMax", "vpDef", "humiditeSpecifique", "densiteAir", "vitesseVent");

    private static final List<DateTimeFormatter> FORMATS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss][.SSSSSS][.SSS]"),
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm[:ss]"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm[:ss]"));

    private static void alias(String canonical, String... names) {
        for (String n : names) ALIASES.put(n, canonical);
    }

    public List<ParsedRow> parse(InputStream in) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        reader.mark(1 << 16);
        String header = Optional.ofNullable(reader.readLine()).orElseThrow(
                () -> new IllegalArgumentException("Fichier vide"));
        reader.reset();
        char sep = header.contains(";") && !header.contains(",") ? ';' : ',';

        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setDelimiter(sep).setHeader().setSkipHeaderRecord(true)
                .setIgnoreEmptyLines(true).setTrim(true).build();

        try (CSVParser parser = format.parse(reader)) {
            Map<String, String> columns = mapColumns(parser.getHeaderNames());
            List<ParsedRow> rows = new ArrayList<>();
            for (CSVRecord rec : parser) {
                rows.add(parseRecord(rec, columns));
            }
            return rows;
        }
    }

    /** canonique -> nom de colonne réel du fichier. */
    private Map<String, String> mapColumns(List<String> headers) {
        Map<String, String> cols = new HashMap<>();
        for (String h : headers) {
            String key = ALIASES.get(h.replace("﻿", "").trim().toLowerCase(Locale.ROOT));
            if (key != null) cols.putIfAbsent(key, h);
        }
        List<String> missing = REQUIRED.stream().filter(c -> !cols.containsKey(c)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Colonnes obligatoires absentes : " + missing);
        }
        boolean hasVector = cols.containsKey("ventX") && cols.containsKey("ventY");
        if (!hasVector && !cols.containsKey("directionVent")) {
            throw new IllegalArgumentException("Colonnes du vent absentes : Wx et Wy, ou wd (deg)");
        }
        return cols;
    }

    ParsedRow parseRecord(CSVRecord rec, Map<String, String> cols) {
        long line = rec.getRecordNumber() + 1;                         // +1 : ligne d'en-tête
        LocalDateTime ts = parseTimestamp(get(rec, cols, "horodatage"));
        if (ts == null) {
            return new ParsedRow(line, null, ParsedRow.Statut.REJETEE, "horodatage illisible");
        }
        try {
            Double wv = number(rec, cols, "vitesseVent");
            Double wx = number(rec, cols, "ventX");
            Double wy = number(rec, cols, "ventY");
            if (wv != null && wv < 0) {                                  // -9999 = panne de capteur
                wv = null;
                wx = null;
                wy = null;
            } else if ((wx == null || wy == null) && wv != null && cols.containsKey("directionVent")) {
                Double wd = number(rec, cols, "directionVent");
                if (wd != null) {
                    double rad = Math.toRadians(wd);
                    wx = wv * Math.cos(rad);
                    wy = wv * Math.sin(rad);
                }
            }
            Measurement m = new Measurement(ts,
                    number(rec, cols, "pression"), number(rec, cols, "temperature"), number(rec, cols, "humidite"),
                    number(rec, cols, "vpMax"), number(rec, cols, "vpDef"), number(rec, cols, "humiditeSpecifique"),
                    number(rec, cols, "densiteAir"), wv, wx, wy);

            String outOfRange = checkRanges(m);
            if (outOfRange != null) {
                return new ParsedRow(line, m, ParsedRow.Statut.REJETEE, "hors plage physique : " + outOfRange);
            }
            return new ParsedRow(line, m, m.complete() ? ParsedRow.Statut.VALIDE : ParsedRow.Statut.INCOMPLETE,
                    m.complete() ? null : "valeur(s) manquante(s)");
        } catch (NumberFormatException e) {
            return new ParsedRow(line, null, ParsedRow.Statut.REJETEE, "valeur non numérique : " + e.getMessage());
        }
    }

    static String checkRanges(Measurement m) {
        Map<String, Double> values = new LinkedHashMap<>();
        values.put("pression", m.pression());
        values.put("temperature", m.temperature());
        values.put("humidite", m.humidite());
        values.put("vpMax", m.vpMax());
        values.put("vpDef", m.vpDef());
        values.put("humiditeSpecifique", m.humiditeSpecifique());
        values.put("densiteAir", m.densiteAir());
        values.put("vitesseVent", m.vitesseVent());
        values.put("ventX", m.ventX());
        values.put("ventY", m.ventY());
        List<String> bad = new ArrayList<>();
        values.forEach((k, v) -> {
            if (v != null && !PhysicalRanges.RANGES.get(k).contains(v)) bad.add(k + "=" + v);
        });
        return bad.isEmpty() ? null : String.join(", ", bad);
    }

    private static String get(CSVRecord rec, Map<String, String> cols, String key) {
        String col = cols.get(key);
        return col == null || !rec.isMapped(col) || !rec.isSet(col) ? null : rec.get(col);
    }

    private static Double number(CSVRecord rec, Map<String, String> cols, String key) {
        String s = get(rec, cols, key);
        if (s == null || s.isBlank() || s.equalsIgnoreCase("nan") || s.equalsIgnoreCase("null")) return null;
        double v = Double.parseDouble(s.replace(',', '.'));
        return Double.isFinite(v) ? v : null;
    }

    static LocalDateTime parseTimestamp(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim();
        if (v.endsWith("Z")) v = v.substring(0, v.length() - 1);
        int plus = v.indexOf('+', 10);
        if (plus > 0) v = v.substring(0, plus);
        for (DateTimeFormatter f : FORMATS) {
            try {
                return LocalDateTime.parse(v, f);
            } catch (DateTimeParseException ignored) {
                // format suivant
            }
        }
        return null;
    }
}

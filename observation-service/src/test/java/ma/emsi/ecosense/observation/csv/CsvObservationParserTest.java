package ma.emsi.ecosense.observation.csv;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CsvObservationParserTest {

    private static final String HEADER =
            "timestamp,p (mbar),T (degC),rh (%),VPmax (mbar),VPdef (mbar),sh (g/kg),rho (g/m**3),wv (m/s),Wx,Wy\n";

    private List<ParsedRow> parse(String body) throws Exception {
        return new CsvObservationParser().parse(new ByteArrayInputStream((HEADER + body).getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void ligneComplete_estValide() throws Exception {
        List<ParsedRow> rows = parse("2016-01-01 01:00:00,990.1,2.5,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n");
        assertEquals(1, rows.size());
        assertEquals(ParsedRow.Statut.VALIDE, rows.get(0).statut());
        assertEquals(LocalDateTime.of(2016, 1, 1, 1, 0), rows.get(0).mesure().horodatage());
    }

    @Test
    void ventNegatif_devientManquant() throws Exception {
        ParsedRow r = parse("2016-01-01 01:00:00,990.1,2.5,80,7.3,1.4,4.6,1270,-9999,-1.2,0.9\n").get(0);
        assertEquals(ParsedRow.Statut.INCOMPLETE, r.statut());
        assertNull(r.mesure().vitesseVent());
        assertNull(r.mesure().ventX());
    }

    @Test
    void valeurManquante_estIncomplete() throws Exception {
        ParsedRow r = parse("2016-01-01 01:00:00,,2.5,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n").get(0);
        assertEquals(ParsedRow.Statut.INCOMPLETE, r.statut());
    }

    @Test
    void temperatureEnKelvin_estRejetee() throws Exception {
        ParsedRow r = parse("2016-01-01 01:00:00,990.1,275.6,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n").get(0);
        assertEquals(ParsedRow.Statut.REJETEE, r.statut());
        assertTrue(r.message().contains("temperature"));
    }

    @Test
    void horodatageIllisible_estRejete() throws Exception {
        ParsedRow r = parse("hier,990.1,2.5,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n").get(0);
        assertEquals(ParsedRow.Statut.REJETEE, r.statut());
    }

    @Test
    void formatsDeDateAcceptes() {
        assertEquals(LocalDateTime.of(2016, 1, 1, 1, 0), CsvObservationParser.parseTimestamp("2016-01-01T01:00:00"));
        assertEquals(LocalDateTime.of(2016, 1, 1, 1, 0), CsvObservationParser.parseTimestamp("01.01.2016 01:00:00"));
        assertEquals(LocalDateTime.of(2016, 1, 1, 1, 0), CsvObservationParser.parseTimestamp("2016-01-01 01:00"));
    }

    @Test
    void separateurPointVirgule_etVirguleDecimale() throws Exception {
        String csv = "timestamp;pression;temperature;humidite;vpmax;vpdef;sh;rho;wv;wx;wy\n"
                + "2016-01-01 01:00:00;990,1;2,5;80;7,3;1,4;4,6;1270;1,8;-1,2;0,9\n";
        List<ParsedRow> rows = new CsvObservationParser().parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)));
        assertEquals(ParsedRow.Statut.VALIDE, rows.get(0).statut());
        assertEquals(2.5, rows.get(0).mesure().temperature(), 1e-9);
    }

    @Test
    void colonneObligatoireAbsente_leveUneErreur() {
        String csv = "timestamp,T (degC)\n2016-01-01 01:00:00,2.5\n";
        assertThrows(IllegalArgumentException.class,
                () -> new CsvObservationParser().parse(new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }
}

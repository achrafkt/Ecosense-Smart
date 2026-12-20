package ma.emsi.ecosense.observation;

import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ObservationApiIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private MeterRegistry metriques;

    private double importees(String statut) {
        return metriques.get("ecosense.observations.imported").tag("statut", statut).counter().count();
    }

    private static String csv() {
        StringBuilder sb = new StringBuilder(
                "timestamp,p (mbar),T (degC),rh (%),VPmax (mbar),VPdef (mbar),sh (g/kg),rho (g/m**3),wv (m/s),Wx,Wy\n");
        for (int h = 1; h <= 80; h++) {
            sb.append(String.format(java.util.Locale.ROOT,
                    "2016-01-%02d %02d:00:00,990.0,%.1f,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9%n", 1 + h / 24, h % 24, 2 + h * 0.1));
        }
        sb.append("2016-02-01 00:00:00,990.0,300.0,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n");   // hors plage
        sb.append("2016-01-01 01:00:00,990.0,2.0,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9\n");    // doublon
        return sb.toString();
    }

    @Test
    void import_puisSerieDe72Heures() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "test.csv", "text/csv", csv().getBytes(StandardCharsets.UTF_8));
        double valides = importees("valide"), rejetees = importees("rejetee"), doublons = importees("doublon");
        mvc.perform(multipart("/api/data/import").file(file).param("capteurCode", "TEST-01"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.nbLignes").value(82))
                .andExpect(jsonPath("$.nbImportees").value(80))
                .andExpect(jsonPath("$.nbRejetees").value(1))
                .andExpect(jsonPath("$.nbDoublons").value(1));
        // compteur Micrometer ecosense.observations.imported (tag statut)
        assertThat(importees("valide") - valides).isEqualTo(80);
        assertThat(importees("rejetee") - rejetees).isEqualTo(1);
        assertThat(importees("doublon") - doublons).isEqualTo(1);

        mvc.perform(get("/api/observations").param("capteurCode", "TEST-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(72));

        mvc.perform(get("/api/observations").param("capteurCode", "INCONNU"))
                .andExpect(status().isNotFound());
    }
}

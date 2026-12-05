package ma.emsi.ecosense.alert;

import ma.emsi.ecosense.alert.client.ObservationClient;
import ma.emsi.ecosense.alert.client.PredictionClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AlertApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @MockBean
    private ObservationClient observationClient;

    @MockBean
    private PredictionClient predictionClient;

    private static final String MESURE = """
            [{"id": 42, "capteurCode": "JENA-01", "horodatage": "2016-07-01T15:00:00",
              "pression": 990.0, "temperature": 38.5, "humidite": 40.0, "vitesseVent": 2.0, "valide": true}]
            """;

    @Test
    void reglesChargees_puisAlerte_acquittement_etDedoublonnage() throws Exception {
        mvc.perform(get("/api/rules")).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(14)));

        mvc.perform(post("/api/alerts/evaluate").contentType(MediaType.APPLICATION_JSON).content(MESURE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mesuresEvaluees").value(1))
                .andExpect(jsonPath("$.alertesCreees").value(1));

        mvc.perform(get("/api/alerts").param("statut", "OUVERTE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].type").value("DEPASSEMENT_SEUIL"))
                .andExpect(jsonPath("$[0].observationId").value(42));

        mvc.perform(post("/api/alerts/evaluate").contentType(MediaType.APPLICATION_JSON).content(MESURE))
                .andExpect(jsonPath("$.alertesCreees").value(0));

        mvc.perform(put("/api/alerts/1/ack")).andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("ACQUITTEE"));
        mvc.perform(get("/api/alerts/stats")).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/alerts/999")).andExpect(status().isNotFound());
    }
}

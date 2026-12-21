package ma.emsi.ecosense.prediction;

import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.ObservationClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.dto.ObservationDto;
import ma.emsi.ecosense.prediction.service.InputRejectedException;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PredictionApiIntegrationTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2016, 6, 1, 0, 0);
    private static final String[][] VARS = {{"T (degC)", "TEMPERATURE"}, {"p (mbar)", "PRESSION"},
            {"rh (%)", "HUMIDITE"}, {"wv (m/s)", "VENT"}};
    private static final int[] HORIZONS = {1, 3, 6, 12, 24};

    @Autowired
    private MockMvc mvc;
    @Autowired
    private MeterRegistry metriques;
    @MockBean
    private ObservationClient observations;
    @MockBean
    private AiClient ai;

    private static List<ObservationDto> serie(int n) {
        List<ObservationDto> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(new ObservationDto((long) i, "JENA-01", T0.plusHours(i), 990.0, 10.0, 70.0, 8.0, 2.0, 5.0,
                    1250.0, 2.0, 1.0, 1.0, true));
        }
        return l;
    }

    private static List<AiDtos.Prediction> vingt(LocalDateTime emission) {
        List<AiDtos.Prediction> l = new ArrayList<>();
        for (int h : HORIZONS) {
            for (String[] v : VARS) l.add(new AiDtos.Prediction(v[0], v[1], h, emission.plusHours(h), 10.0 + h));
        }
        return l;
    }

    @Test
    void prevision_archivage_remplacement_et_valeurs() throws Exception {
        LocalDateTime emission = T0.plusHours(71);
        when(observations.fenetre(eq("JENA-01"), eq(72), any())).thenReturn(serie(72));
        when(ai.predict(any())).thenReturn(new AiDtos.PredictResponse("gru", emission, vingt(emission),
                Map.of("model", 2.5, "total", 7.0)));

        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{\"modele\":\"GRU\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.valeurs", hasSize(20)))
                .andExpect(jsonPath("$.latenceModeleMs").value(2.5))
                .andExpect(jsonPath("$.dateEmission").value(startsWith("2016-06-03T23:00")));
        // métriques métier : timer ecosense.prediction.latency et compteur ecosense.predictions.archived
        assertThat(metriques.get("ecosense.prediction.latency").tags("modele", "GRU", "source", "DEMANDE").timer().count())
                .isEqualTo(1);
        assertThat(metriques.get("ecosense.predictions.archived").tags("modele", "GRU", "source", "DEMANDE").counter().count())
                .isEqualTo(1.0);

        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/predictions")).andExpect(jsonPath("$", hasSize(1)));   // remplacée, pas dupliquée

        mvc.perform(get("/api/predictions/values").param("horizon", "1")
                        .param("debut", "2016-06-04T00:00:00").param("fin", "2016-06-04T00:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(4)))
                .andExpect(jsonPath("$[0].valeur").value(11.0));
    }

    @Test
    void historiqueInsuffisant_422() throws Exception {
        when(observations.fenetre(any(), anyInt(), any())).thenReturn(serie(10));
        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void refusDuModele_422() throws Exception {
        when(observations.fenetre(any(), anyInt(), any())).thenReturn(serie(72));
        when(ai.predict(any())).thenThrow(new InputRejectedException("values outside physical ranges"));
        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void calculEnLot() throws Exception {
        when(observations.intervalle(any(), any(), any())).thenReturn(serie(100));
        List<AiDtos.Forecast> f = new ArrayList<>();
        for (int k = 0; k < 3; k++) f.add(new AiDtos.Forecast(T0.plusHours(71 + k), vingt(T0.plusHours(71 + k))));
        when(ai.batch(any())).thenReturn(new AiDtos.BatchResponse("gru", 29, 3, 26, Map.of("model", 30.0), f));

        mvc.perform(post("/api/predictions/batch").param("debut", "2016-06-03T23:00:00")
                        .param("fin", "2016-06-04T01:00:00").param("reevaluer", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previsions").value(3))
                .andExpect(jsonPath("$.ignorees").value(26));

        mvc.perform(get("/api/predictions/values").param("horizon", "1")
                        .param("debut", "2016-06-04T00:00:00").param("fin", "2016-06-04T02:00:00"))
                .andExpect(jsonPath("$", hasSize(12)));
    }
}

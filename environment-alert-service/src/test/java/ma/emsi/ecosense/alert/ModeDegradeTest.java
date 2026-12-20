package ma.emsi.ecosense.alert;

import feign.Request;
import io.micrometer.core.instrument.MeterRegistry;
import feign.RetryableException;
import ma.emsi.ecosense.alert.client.feign.ObservationFeignClient;
import ma.emsi.ecosense.alert.client.feign.PredictionFeignClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * prediction-service injoignable : après 1 appel + 2 nouvelles tentatives (Resilience4j « predictionValues »),
 * la règle ECART_PREVISION est omise (WARN « règle ECART omise ») et les trois autres règles sont appliquées.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ModeDegradeTest {

    private static final Request REQ = Request.create(Request.HttpMethod.GET, "http://prediction-service/api/predictions/values",
            new HashMap<>(), new byte[0], StandardCharsets.UTF_8, null);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private MeterRegistry metriques;

    private double alertesCreees(String type, String severite, String variable) {
        var c = metriques.find("ecosense.alerts.created").tags("type", type, "severite", severite, "variable", variable)
                .counter();
        return c == null ? 0 : c.count();
    }
    @MockBean
    private PredictionFeignClient predictions;
    @MockBean
    private ObservationFeignClient observations;

    // 38,5 °C : dépassement du seuil fixe (35 °C) ; humidité 130 % : hors plage physique
    private static final String MESURE = """
            [{"id": 7, "capteurCode": "DEGRADE-01", "horodatage": "2016-08-01T15:00:00",
              "pression": 990.0, "temperature": 38.5, "humidite": 130.0, "vitesseVent": 2.0, "valide": true}]
            """;

    @Test
    void previsionsIndisponibles_regleEcartOmise_autresReglesAppliquees(CapturedOutput sortie) throws Exception {
        when(observations.intervalle(anyString(), anyString(), anyString())).thenReturn(List.of());
        when(predictions.valeurs(anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new RetryableException(-1, "Connection refused", Request.HttpMethod.GET, (Long) null, REQ));

        double seuil = alertesCreees("DEPASSEMENT_SEUIL", "AVERTISSEMENT", "TEMPERATURE");
        double plage = alertesCreees("PLAGE_PHYSIQUE", "CRITIQUE", "HUMIDITE");
        mvc.perform(post("/api/alerts/evaluate").contentType(MediaType.APPLICATION_JSON).content(MESURE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mesuresEvaluees").value(1))
                .andExpect(jsonPath("$.previsionsDisponibles").value(0))
                .andExpect(jsonPath("$.alertesCreees").value(2));

        // compteur Micrometer ecosense.alerts.created (après commit), tags type / sévérité / variable
        assertThat(alertesCreees("DEPASSEMENT_SEUIL", "AVERTISSEMENT", "TEMPERATURE") - seuil).isEqualTo(1);
        assertThat(alertesCreees("PLAGE_PHYSIQUE", "CRITIQUE", "HUMIDITE") - plage).isEqualTo(1);
        verify(predictions, times(3)).valeurs(anyString(), anyString(), anyString(), anyInt());
        assertThat(sortie.getOut()).contains("WARN").contains("règle ECART omise");
        mvc.perform(get("/api/alerts").param("capteurCode", "DEGRADE-01"))
                .andExpect(jsonPath("$[?(@.type == 'DEPASSEMENT_SEUIL')]").exists())
                .andExpect(jsonPath("$[?(@.type == 'PLAGE_PHYSIQUE')]").exists())
                .andExpect(jsonPath("$[?(@.type == 'ECART_PREVISION')]").doesNotExist());
    }
}

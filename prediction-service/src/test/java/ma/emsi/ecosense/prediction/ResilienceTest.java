package ma.emsi.ecosense.prediction;

import feign.FeignException;
import feign.Request;
import feign.RetryableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.feign.AiBatchFeignClient;
import ma.emsi.ecosense.prediction.client.feign.AiPredictFeignClient;
import ma.emsi.ecosense.prediction.client.feign.ObservationFeignClient;
import ma.emsi.ecosense.prediction.dto.ObservationDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Resilience4j avec la configuration réelle (application.yml) : disjoncteur « aiInference » (fenêtre de 20 appels,
 * 50 %, 30 s ouvert, 3 appels en half-open) et nouvelles tentatives « observationService » sur les GET.
 * Les clients OpenFeign sont simulés.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@AutoConfigureObservability(tracing = false)   // /actuator/prometheus actif (désactivé par défaut en test)
class ResilienceTest {

    private static final Request REQ = Request.create(Request.HttpMethod.POST, "http://ai-inference/predict",
            new HashMap<>(), new byte[0], StandardCharsets.UTF_8, null);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private CircuitBreakerRegistry disjoncteurs;
    @MockBean
    private AiPredictFeignClient aiPredict;
    @MockBean
    private AiBatchFeignClient aiBatch;
    @MockBean
    private ObservationFeignClient observations;

    private CircuitBreaker cb;

    @BeforeEach
    void init() {
        cb = disjoncteurs.circuitBreaker(AiClient.CIRCUIT);
        cb.reset();
        reset(aiPredict, observations);
        when(observations.fenetre(anyString(), anyInt(), any())).thenReturn(serie(72));
    }

    private static List<ObservationDto> serie(int n) {
        LocalDateTime t0 = LocalDateTime.of(2016, 6, 1, 0, 0);
        List<ObservationDto> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(new ObservationDto((long) i, "JENA-01", t0.plusHours(i), 990.0, 10.0, 70.0, 8.0, 2.0, 5.0,
                    1250.0, 2.0, 1.0, 1.0, true));
        }
        return l;
    }

    private static RetryableException injoignable() {
        return new RetryableException(-1, "Connection refused", Request.HttpMethod.GET, (Long) null, REQ);
    }

    private ResultActions prevoir() throws Exception {
        return mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{\"modele\":\"GRU\"}"));
    }

    @Test
    void configurationDuDisjoncteur() {
        var c = cb.getCircuitBreakerConfig();
        assertThat(c.getSlidingWindowSize()).isEqualTo(20);
        assertThat(c.getFailureRateThreshold()).isEqualTo(50f);
        assertThat(c.getPermittedNumberOfCallsInHalfOpenState()).isEqualTo(3);
        assertThat(c.getWaitIntervalFunctionInOpenState().apply(1)).isEqualTo(30_000L);
    }

    @Test
    void aiInferenceEnPanne_503_puisDisjoncteurOuvert_503ImmediatSansAppel() throws Exception {
        when(aiPredict.predict(any())).thenThrow(injoignable());
        for (int i = 0; i < 10; i++) {
            prevoir().andExpect(status().isServiceUnavailable())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        verify(aiPredict, times(10)).predict(any());

        clearInvocations(aiPredict);
        long t0 = System.nanoTime();
        prevoir().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("disjoncteur aiInference ouvert")));
        assertThat((System.nanoTime() - t0) / 1e6).isLessThan(1000);
        verify(aiPredict, never()).predict(any());
    }

    @Test
    void erreur422DuModele_nOuvrePasLeDisjoncteur() throws Exception {
        FeignException e422 = FeignException.errorStatus("predict", feign.Response.builder().status(422)
                .reason("Unprocessable").request(REQ).body("{\"detail\":\"fenêtre invalide\"}", StandardCharsets.UTF_8)
                .headers(new HashMap<>()).build());
        when(aiPredict.predict(any())).thenThrow(e422);
        for (int i = 0; i < 12; i++) prevoir().andExpect(status().isUnprocessableEntity());
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(cb.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    void lectureGet_nouvellesTentativesSiInjoignable() throws Exception {
        when(observations.fenetre(anyString(), anyInt(), any()))
                .thenThrow(injoignable()).thenThrow(injoignable()).thenReturn(serie(72));
        when(aiPredict.predict(any())).thenThrow(injoignable());   // l'appel au modèle échoue ensuite : 503
        prevoir().andExpect(status().isServiceUnavailable());
        verify(observations, times(3)).fenetre(anyString(), anyInt(), any());   // 1 appel + 2 nouvelles tentatives
    }

    @Test
    void lectureGet_pasDeNouvelleTentativeSurUn404NiSurUnDelaiDeLecture() throws Exception {
        FeignException e404 = FeignException.errorStatus("fenetre", feign.Response.builder().status(404)
                .reason("Not Found").request(REQ).headers(new HashMap<>()).build());
        when(observations.fenetre(anyString(), anyInt(), any())).thenThrow(e404);
        prevoir().andExpect(status().isNotFound());
        verify(observations, times(1)).fenetre(anyString(), anyInt(), any());

        reset(observations);
        RetryableException delai = new RetryableException(-1, "Read timed out", Request.HttpMethod.GET,
                new SocketTimeoutException("Read timed out"), (Long) null, REQ);
        when(observations.fenetre(anyString(), anyInt(), any())).thenThrow(delai);
        prevoir().andExpect(status().isServiceUnavailable());
        verify(observations, times(1)).fenetre(anyString(), anyInt(), any());
    }

    @Test
    void actuatorExposeLesDisjoncteurs() throws Exception {
        mvc.perform(get("/actuator/circuitbreakers")).andExpect(status().isOk())
                .andExpect(jsonPath("$.circuitBreakers.aiInference.state").value("CLOSED"));
        // statut global sans importance ici (pas de broker RabbitMQ pendant les tests)
        mvc.perform(get("/actuator/health"))
                .andExpect(jsonPath("$.components.circuitBreakers.details.aiInference.details.state").value("CLOSED"));
    }

    @Test
    void prometheusExposeLEtatDuDisjoncteur() throws Exception {
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.matchesRegex(
                        "(?s).*resilience4j_circuitbreaker_state\\{[^}]*name=\"aiInference\"[^}]*state=\"closed\"\\} 1\\.0.*")));
    }
}

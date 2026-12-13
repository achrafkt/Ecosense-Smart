package ma.emsi.ecosense.prediction;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.AlertClient;
import ma.emsi.ecosense.prediction.client.ObservationClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.dto.ObservationDto;
import ma.emsi.ecosense.prediction.service.InputRejectedException;
import ma.emsi.ecosense.prediction.service.NotFoundException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Contrats des clients OpenFeign, par de vrais appels HTTP : observation-service, ai-inference et
 * environment-alert-service sont remplacés par un serveur local (découverte « simple », sans Eureka).
 * Vérifie l'encodage ISO-8601 des dates, la traduction des erreurs (404, 422, 503) et le délai de /predict.
 */
@SpringBootTest(properties = "spring.cloud.openfeign.client.config.aiPredict.read-timeout=500")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FeignContractTest {

    private static final Map<String, String> RECU = new ConcurrentHashMap<>();
    private static final HttpServer STUB = demarrer();

    private static final String OBS = """
            {"id": %d, "capteurCode": "%s", "horodatage": "2016-06-%02dT%02d:00:00", "pression": 990.0,
             "temperature": 10.0, "humidite": 70.0, "vpMax": 8.0, "vpDef": 2.0, "humiditeSpecifique": 5.0,
             "densiteAir": 1250.0, "vitesseVent": 2.0, "ventX": 1.0, "ventY": 1.0, "valide": true}""";
    private static final String PREDICT = """
            {"model": "gru", "issued_at": "2016-06-03T23:00:00", "latency_ms": {"model": 2.5},
             "predictions": [{"variable": "T (degC)", "variable_code": "TEMPERATURE", "horizon_h": 1,
                              "target_time": "2016-06-04T00:00:00", "value": 11.5}]}""";

    private static HttpServer demarrer() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/observations", ex -> {
                String q = ex.getRequestURI().getRawQuery();
                RECU.put("observations", q);
                if (q.contains("capteurCode=INCONNU")) {
                    repondre(ex, 404, "{\"detail\":\"capteur inconnu\"}");
                    return;
                }
                String capteur = q.replaceAll(".*capteurCode=([^&]*).*", "$1");
                StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < 72; i++) {
                    sb.append(i == 0 ? "" : ",").append(OBS.formatted(i, capteur, 1 + i / 24, i % 24));
                }
                repondre(ex, 200, sb.append("]").toString());
            });
            s.createContext("/predict", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                String chemin = ex.getRequestURI().getPath();
                RECU.put(chemin, body);
                if (body.contains("\"capteurCode\":\"REFUS\"")) {
                    repondre(ex, 422, "{\"detail\":\"values outside physical ranges\"}");
                } else if (body.contains("\"model\":\"transformer\"")) {
                    attendre(1500);
                    repondre(ex, 200, PREDICT);
                } else if (chemin.equals("/predict/batch")) {
                    repondre(ex, 200, "{\"model\": \"gru\", \"windows\": 1, \"forecasts_count\": 1, \"skipped\": 0,"
                            + " \"latency_ms\": {\"model\": 4.0}, \"forecasts\": [{\"issued_at\": \"2016-06-03T23:00:00\","
                            + " \"predictions\": []}]}");
                } else {
                    repondre(ex, 200, PREDICT);
                }
            });
            s.createContext("/api/alerts/reevaluate", ex -> {
                RECU.put("reevaluate", ex.getRequestMethod() + " " + ex.getRequestURI().getRawQuery());
                repondre(ex, 200, "{\"alertesCreees\": 3}");
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void repondre(HttpExchange ex, int code, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    private static void attendre(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry r) {
        String uri = "http://127.0.0.1:" + STUB.getAddress().getPort();
        for (String s : List.of("observation-service", "ai-inference", "environment-alert-service")) {
            r.add("spring.cloud.discovery.client.simple.instances." + s + "[0].uri", () -> uri);
        }
    }

    @AfterAll
    static void arreter() {
        STUB.stop(0);
    }

    @Autowired
    private ObservationClient observations;
    @Autowired
    private AiClient ai;
    @Autowired
    private AlertClient alertes;
    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void vider() {
        RECU.clear();
    }

    @Test
    void observations_parametresIsoEtLecture() {
        List<ObservationDto> l = observations.fenetre("JENA-01", 72, LocalDateTime.of(2016, 6, 3, 23, 0));
        assertThat(RECU.get("observations")).isEqualTo("capteurCode=JENA-01&heures=72&fin=2016-06-03T23%3A00%3A00");
        assertThat(l).hasSize(72);
        assertThat(l.get(71).horodatage()).isEqualTo(LocalDateTime.of(2016, 6, 3, 23, 0));

        observations.fenetre("JENA-01", 72, null);
        assertThat(RECU.get("observations")).isEqualTo("capteurCode=JENA-01&heures=72");

        observations.intervalle("JENA-01", LocalDateTime.of(2016, 6, 1, 0, 0), LocalDateTime.of(2016, 6, 2, 0, 0));
        assertThat(RECU.get("observations"))
                .isEqualTo("capteurCode=JENA-01&debut=2016-06-01T00%3A00%3A00&fin=2016-06-02T00%3A00%3A00");

        assertThatThrownBy(() -> observations.fenetre("INCONNU", 72, null)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void aiInference_corpsIso8601_reponseEtLot() {
        List<ObservationDto> serie = observations.fenetre("JENA-01", 72, null);
        AiDtos.PredictResponse r = ai.predict(new AiDtos.PredictRequest("gru", serie));
        assertThat(RECU.get("/predict")).contains("\"horodatage\":\"2016-06-01T00:00:00\"").doesNotContain("[2016,");
        assertThat(r.issuedAt()).isEqualTo(LocalDateTime.of(2016, 6, 3, 23, 0));
        assertThat(r.predictions()).singleElement().satisfies(p -> {
            assertThat(p.variableCode()).isEqualTo("TEMPERATURE");
            assertThat(p.targetTime()).isEqualTo(LocalDateTime.of(2016, 6, 4, 0, 0));
        });

        AiDtos.BatchResponse b = ai.batch(new AiDtos.BatchRequest("gru", serie,
                LocalDateTime.of(2016, 6, 3, 23, 0), LocalDateTime.of(2016, 6, 3, 23, 0)));
        assertThat(RECU.get("/predict/batch")).contains("\"debut\":\"2016-06-03T23:00:00\"");
        assertThat(b.forecastsCount()).isEqualTo(1);
    }

    @Test
    void aiInference_refus422_etDelaiDepasse503() {
        assertThatThrownBy(() -> ai.predict(new AiDtos.PredictRequest("gru",
                observations.fenetre("REFUS", 72, null))))
                .isInstanceOf(InputRejectedException.class)
                .hasMessage("ai-inference : values outside physical ranges");
        assertThatThrownBy(() -> ai.predict(new AiDtos.PredictRequest("transformer", List.of())))
                .isInstanceOf(UpstreamException.class)
                .hasMessageStartingWith("ai-inference injoignable");
    }

    @Test
    void problemDetail_422_et_503_inchanges() throws Exception {
        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capteurCode\":\"REFUS\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value("ai-inference : values outside physical ranges"));
        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modele\":\"TRANSFORMER\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.detail", containsString("ai-inference injoignable")));
    }

    @Test
    void reevaluationDesAlertes() {
        Map<String, Object> r = alertes.reevaluer("JENA-01", LocalDateTime.of(2016, 6, 4, 0, 0),
                LocalDateTime.of(2016, 6, 5, 0, 0));
        assertThat(r).containsEntry("alertesCreees", 3);
        assertThat(RECU.get("reevaluate"))
                .isEqualTo("POST capteurCode=JENA-01&debut=2016-06-04T00%3A00%3A00&fin=2016-06-05T00%3A00%3A00");
    }
}

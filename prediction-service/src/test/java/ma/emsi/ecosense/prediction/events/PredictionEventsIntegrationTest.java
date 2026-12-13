package ma.emsi.ecosense.prediction.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.ObservationClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.dto.ObservationDto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Prévisions -> événements sur un vrai RabbitMQ (Testcontainers ; ignoré si Docker est indisponible). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "ecosense.events.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PredictionEventsIntegrationTest {

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management");

    private static final String FILE = "test.prediction.events";
    private static final LocalDateTime T0 = LocalDateTime.of(2016, 6, 1, 0, 0);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private AmqpAdmin admin;
    @Autowired
    private ObjectMapper json;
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

    private static List<AiDtos.Prediction> valeurs(LocalDateTime emission) {
        return List.of(new AiDtos.Prediction("T (degC)", "TEMPERATURE", 1, emission.plusHours(1), 11.0));
    }

    @BeforeEach
    void fileDEcoute() {
        Queue q = new Queue(FILE, false, false, false);
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(Events.EXCHANGE)).with("prediction.#"));
        admin.purgeQueue(FILE);
        when(observations.fenetre(any(), anyInt(), any())).thenReturn(serie(72));
        when(observations.intervalle(any(), any(), any())).thenReturn(serie(100));
    }

    private List<JsonNode> recevoirTout() throws Exception {
        List<JsonNode> l = new ArrayList<>();
        Message m;
        while ((m = rabbit.receive(FILE, 3_000)) != null) l.add(json.readTree(m.getBody()));
        return l;
    }

    @Test
    void previsionALaDemande_predictionCreated() throws Exception {
        LocalDateTime emission = T0.plusHours(71);
        when(ai.predict(any())).thenReturn(new AiDtos.PredictResponse("gru", emission, valeurs(emission),
                Map.of("model", 2.5)));
        mvc.perform(post("/api/predictions").contentType(MediaType.APPLICATION_JSON).content("{\"modele\":\"GRU\"}")
                .header("X-Correlation-Id", "corr-pred")).andExpect(status().isCreated());

        List<JsonNode> msgs = recevoirTout();
        assertThat(msgs).hasSize(1);
        JsonNode e = msgs.get(0);
        assertThat(e.get("type").asText()).isEqualTo("prediction.created");
        assertThat(e.get("traceId").asText()).isEqualTo("corr-pred");
        assertThat(e.get("payload").get("previsionId").asLong()).isPositive();
        assertThat(e.get("payload").get("modele").asText()).isEqualTo("GRU");
        assertThat(e.get("payload").get("dateEmission").asText()).isEqualTo("2016-06-03T23:00:00");
        assertThat(e.get("payload").get("latenceTotaleMs").asDouble()).isPositive();
    }

    @Test
    void lot_reponseSansAttente_puisPredictionBatchCompleted() throws Exception {
        List<AiDtos.Forecast> f = new ArrayList<>();
        for (int k = 0; k < 3; k++) f.add(new AiDtos.Forecast(T0.plusHours(71 + k), valeurs(T0.plusHours(71 + k))));
        when(ai.batch(any())).thenReturn(new AiDtos.BatchResponse("gru", 29, 3, 26, Map.of("model", 30.0), f));

        mvc.perform(post("/api/predictions/batch").param("debut", "2016-06-03T23:00:00")
                        .param("fin", "2016-06-04T01:00:00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.previsions").value(3))
                .andExpect(jsonPath("$.reevaluationAlertes.mode").value("asynchrone"));

        List<JsonNode> msgs = recevoirTout();
        assertThat(msgs).hasSize(1);
        JsonNode p = msgs.get(0).get("payload");
        assertThat(msgs.get(0).get("type").asText()).isEqualTo("prediction.batch.completed");
        assertThat(p.get("capteurCode").asText()).isEqualTo("JENA-01");
        assertThat(p.get("modele").asText()).isEqualTo("GRU");
        assertThat(p.get("debut").asText()).isEqualTo("2016-06-03T23:00:00");
        assertThat(p.get("fin").asText()).isEqualTo("2016-06-04T01:00:00");
        assertThat(p.get("nbPrevisions").asInt()).isEqualTo(3);

        mvc.perform(post("/api/predictions/batch").param("debut", "2016-06-03T23:00:00")
                        .param("fin", "2016-06-04T01:00:00").param("reevaluer", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reevaluationAlertes").doesNotExist());
        assertThat(recevoirTout()).isEmpty();
    }
}

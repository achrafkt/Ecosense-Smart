package ma.emsi.ecosense.alert.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.ecosense.alert.client.ObservationClient;
import ma.emsi.ecosense.alert.client.PredictionClient;
import ma.emsi.ecosense.alert.repository.AlerteRepository;
import ma.emsi.ecosense.alert.service.AlertService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Bout en bout avec un vrai RabbitMQ (Testcontainers ; ignoré si Docker est indisponible) : topologie,
 * consommation, idempotence, tentatives puis DLQ, et publication de alert.raised / alert.acknowledged.
 * Les messages entrants sont construits à la main, comme les publierait un autre service (autre classe Java).
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {"spring.rabbitmq.listener.simple.auto-startup=true", "ecosense.events.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class RabbitEventsIntegrationTest {

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management");

    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private AmqpAdmin admin;
    @Autowired
    private AlerteRepository alertes;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private MockMvc mvc;
    @SpyBean
    private AlertService service;
    @MockBean
    private ObservationClient observations;
    @MockBean
    private PredictionClient predictions;

    private static String envelope(String type, String traceId, String payload) {
        return """
                {"eventId": "%s", "type": "%s", "version": 1, "occurredAt": "2026-12-13T10:00:00Z",
                 "source": "observation-service", "traceId": "%s", "payload": %s}
                """.formatted(java.util.UUID.randomUUID(), type, traceId, payload);
    }

    private static String mesure(String capteur, String horodatage, double temperature) {
        return """
                {"capteurCode": "%s", "importId": 7, "observations": [
                  {"id": 42, "capteurCode": "%s", "horodatage": "%s", "pression": 990.0,
                   "temperature": %s, "humidite": 40.0, "vitesseVent": 2.0, "valide": true}]}
                """.formatted(capteur, capteur, horodatage, temperature);
    }

    private void publier(String routingKey, String body) {
        Message m = MessageBuilder.withBody(body.getBytes(StandardCharsets.UTF_8))
                .setContentType("application/json")
                .setHeader("__TypeId__", "ma.emsi.ecosense.observation.events.EventEnvelope")   // classe d'un autre service
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT).build();
        rabbit.send(Events.EXCHANGE, routingKey, m);
    }

    private static void attendre(BooleanSupplier condition, long ms) throws InterruptedException {
        long fin = System.currentTimeMillis() + ms;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > fin) throw new AssertionError("condition non atteinte en " + ms + " ms");
            Thread.sleep(100);
        }
    }

    private int messages(String file) {
        QueueInformation q = admin.getQueueInfo(file);
        return q == null ? -1 : q.getMessageCount();
    }

    private JsonNode recevoir(String file) throws Exception {
        Message m = rabbit.receive(file, 10_000);
        assertThat(m).as("message dans " + file).isNotNull();
        return json.readTree(m.getBody());
    }

    @BeforeEach
    void init() {
        alertes.deleteAll();
        rabbit.setReceiveTimeout(0);
        while (rabbit.receive(Events.Q_NOTIFICATIONS) != null) { /* vide notification.q */ }
        when(observations.intervalle(anyString(), any(), any())).thenReturn(List.of());
        when(predictions.valeurs(anyString(), any(), any(), anyInt())).thenReturn(List.of());
    }

    @Test
    void topologieDeclaree() {
        for (String q : List.of(Events.Q_OBSERVATIONS, Events.Q_PREDICTIONS, Events.Q_NOTIFICATIONS,
                Events.Q_OBSERVATIONS + ".dlq", Events.Q_PREDICTIONS + ".dlq")) {
            assertThat(admin.getQueueInfo(q)).as(q).isNotNull();
        }
        assertThat(admin.getQueueProperties(Events.Q_OBSERVATIONS)).isNotNull();
    }

    @Test
    void observationValidee_alerteCreee_alertRaised_puisIdempotence() throws Exception {
        String corps = envelope(Events.OBSERVATION_VALIDATED, "trace-it-1",
                mesure("JENA-IT", "2016-07-01T15:00:00", 38.5));
        publier(Events.OBSERVATION_VALIDATED, corps);
        attendre(() -> alertes.count() == 1, 15_000);

        JsonNode raised = recevoir(Events.Q_NOTIFICATIONS);
        assertThat(raised.get("type").asText()).isEqualTo(Events.ALERT_RAISED);
        assertThat(raised.get("version").asInt()).isEqualTo(1);
        assertThat(raised.get("source").asText()).isEqualTo("environment-alert-service");
        assertThat(raised.get("traceId").asText()).isEqualTo("trace-it-1");      // propagé depuis l'événement reçu
        assertThat(raised.get("payload").get("type").asText()).isEqualTo("DEPASSEMENT_SEUIL");
        assertThat(raised.get("payload").get("horodatage").asText()).isEqualTo("2016-07-01T15:00:00");

        publier(Events.OBSERVATION_VALIDATED, corps);                              // message rejoué
        attendre(() -> messages(Events.Q_OBSERVATIONS) == 0, 10_000);
        verify(service, timeout(10_000).times(2)).evaluer(any());
        assertThat(alertes.count()).isEqualTo(1);
        assertThat(messages(Events.Q_OBSERVATIONS + ".dlq")).isZero();

        Long id = alertes.findAll().get(0).getId();
        mvc.perform(put("/api/alerts/" + id + "/ack")).andExpect(status().isOk());
        JsonNode ack = recevoir(Events.Q_NOTIFICATIONS);
        assertThat(ack.get("type").asText()).isEqualTo(Events.ALERT_ACKNOWLEDGED);
        assertThat(ack.get("payload").get("statut").asText()).isEqualTo("ACQUITTEE");
    }

    @Test
    void echecRepete_troisTentatives_puisDlq() throws Exception {
        when(observations.intervalle(eq("POISON"), any(), any())).thenThrow(new IllegalStateException("panne simulée"));
        long t0 = System.currentTimeMillis();
        publier(Events.OBSERVATION_VALIDATED, envelope(Events.OBSERVATION_VALIDATED, "trace-poison",
                mesure("POISON", "2016-07-01T15:00:00", 20.0)));

        JsonNode mort = recevoir(Events.Q_OBSERVATIONS + ".dlq");
        long duree = System.currentTimeMillis() - t0;
        assertThat(mort.get("traceId").asText()).isEqualTo("trace-poison");
        verify(observations, times(3)).intervalle(eq("POISON"), any(), any());    // 3 tentatives
        assertThat(duree).isGreaterThanOrEqualTo(3_000);                           // backoff 1 s puis 2 s
        assertThat(messages(Events.Q_OBSERVATIONS)).isZero();
        assertThat(alertes.count()).isZero();
    }

    @Test
    void messageIllisible_versDlq() throws Exception {
        publier(Events.OBSERVATION_VALIDATED, "{\"payload\": \"pas un objet\"}");
        Message m = rabbit.receive(Events.Q_OBSERVATIONS + ".dlq", 15_000);
        assertThat(m).isNotNull();
        assertThat(new String(m.getBody(), StandardCharsets.UTF_8)).contains("pas un objet");
    }

    @Test
    void lotDePrevisions_reevaluationDecaleeDuneHeure_GRUseulement() throws Exception {
        publier(Events.PREDICTION_BATCH_COMPLETED, envelope(Events.PREDICTION_BATCH_COMPLETED, "trace-lot",
                """
                {"capteurCode": "JENA-IT", "modele": "GRU", "debut": "2016-06-03T23:00:00",
                 "fin": "2016-06-04T01:00:00", "nbPrevisions": 3}"""));
        verify(service, timeout(10_000)).reevaluer("JENA-IT", LocalDateTime.of(2016, 6, 4, 0, 0),
                LocalDateTime.of(2016, 6, 4, 2, 0));

        publier(Events.PREDICTION_BATCH_COMPLETED, envelope(Events.PREDICTION_BATCH_COMPLETED, "trace-lot-2",
                """
                {"capteurCode": "JENA-TR", "modele": "TRANSFORMER", "debut": "2016-06-03T23:00:00",
                 "fin": "2016-06-04T01:00:00", "nbPrevisions": 3}"""));
        attendre(() -> messages(Events.Q_PREDICTIONS) == 0, 10_000);
        Thread.sleep(500);
        verify(service, never()).reevaluer(eq("JENA-TR"), any(), any());
        assertThat(messages(Events.Q_PREDICTIONS + ".dlq")).isZero();
    }
}

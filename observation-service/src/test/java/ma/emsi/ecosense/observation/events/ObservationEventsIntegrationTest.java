package ma.emsi.ecosense.observation.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.ecosense.observation.service.ImportService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Import -> observation.validated sur un vrai RabbitMQ (Testcontainers ; ignoré si Docker est indisponible). */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "ecosense.events.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ObservationEventsIntegrationTest {

    @Container
    @ServiceConnection
    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:3.13-management");

    private static final String FILE = "test.observation.validated";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private RabbitTemplate rabbit;
    @Autowired
    private AmqpAdmin admin;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private ImportService imports;
    @Autowired
    private PlatformTransactionManager tx;

    private static String csv(int heures, int jourDebut) {
        StringBuilder sb = new StringBuilder(
                "timestamp,p (mbar),T (degC),rh (%),VPmax (mbar),VPdef (mbar),sh (g/kg),rho (g/m**3),wv (m/s),Wx,Wy\n");
        java.time.LocalDateTime t0 = java.time.LocalDateTime.of(2016, 1, 5, 0, 0).plusDays(jourDebut);   // hors changements d'heure (H2 + fuseau local)
        for (int h = 0; h < heures; h++) {
            sb.append(String.format(Locale.ROOT, "%s,990.0,%.1f,80,7.3,1.4,4.6,1270,1.8,-1.2,0.9%n",
                    t0.plusHours(h).toString().replace('T', ' ') + ":00", 12 + h * 0.001));
        }
        return sb.toString();
    }

    @BeforeEach
    void fileDEcoute() {
        Queue q = new Queue(FILE, false, false, false);
        admin.declareQueue(q);
        admin.declareBinding(BindingBuilder.bind(q).to(new TopicExchange(Events.EXCHANGE)).with(Events.OBSERVATION_VALIDATED));
        admin.purgeQueue(FILE);
    }

    private List<JsonNode> recevoirTout() throws Exception {
        List<JsonNode> l = new ArrayList<>();
        Message m;
        while ((m = rabbit.receive(FILE, 3_000)) != null) {
            assertThat(m.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
            l.add(json.readTree(m.getBody()));
        }
        return l;
    }

    @Test
    void importParLaPasserelleInterne_publieApresCommit_paquetsDe500() throws Exception {
        MockMultipartFile f = new MockMultipartFile("file", "t.csv", "text/csv", csv(1100, 0).getBytes(StandardCharsets.UTF_8));
        mvc.perform(multipart("/api/data/import").file(f).param("capteurCode", "IT-01")
                        .header("X-Correlation-Id", "corr-it-1"))
                .andExpect(status().isCreated());

        List<JsonNode> msgs = recevoirTout();
        assertThat(msgs).hasSize(3);
        assertThat(msgs).extracting(n -> n.get("payload").get("observations").size()).containsExactly(500, 500, 100);
        JsonNode e = msgs.get(0);
        assertThat(e.get("type").asText()).isEqualTo("observation.validated");
        assertThat(e.get("version").asInt()).isEqualTo(1);
        assertThat(e.get("source").asText()).isEqualTo("observation-service");
        assertThat(e.get("traceId").asText()).isEqualTo("corr-it-1");
        assertThat(e.get("eventId").asText()).hasSize(36);
        assertThat(e.get("occurredAt").asText()).endsWith("Z");
        assertThat(e.get("payload").get("capteurCode").asText()).isEqualTo("IT-01");
        assertThat(e.get("payload").get("importId").asLong()).isPositive();
        assertThat(e.get("payload").get("observations").get(0).get("horodatage").asText()).isEqualTo("2016-01-05T00:00:00");
    }

    @Test
    void importAnnule_aucunMessage() throws Exception {
        new TransactionTemplate(tx).executeWithoutResult(s -> {
            try {
                imports.importCsv(new ByteArrayInputStream(csv(10, 40).getBytes(StandardCharsets.UTF_8)), "r.csv", "IT-02");
            } catch (java.io.IOException ex) {
                throw new IllegalStateException(ex);
            }
            s.setRollbackOnly();
        });
        assertThat(recevoirTout()).isEmpty();
    }
}

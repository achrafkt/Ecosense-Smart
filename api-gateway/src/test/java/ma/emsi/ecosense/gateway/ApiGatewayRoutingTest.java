package ma.emsi.ecosense.gateway;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Les trois services sont remplacés par un serveur HTTP local (découverte « simple », sans Eureka)
 * qui renvoie le nom du service visé et note les X-Correlation-Id reçus.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ecosense.security.enabled=false")   // routage seul ; sécurité : GatewaySecurity*Test
class ApiGatewayRoutingTest {

    private static final List<String> RECUS = new CopyOnWriteArrayList<>();
    private static final List<String> RECUS_RABBIT = new CopyOnWriteArrayList<>();
    private static final HttpServer STUB = demarrer();

    private static HttpServer demarrer() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/api/health/checks/alarms", ex -> {   // API de management RabbitMQ
                RECUS_RABBIT.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
                byte[] b = "{\"status\":\"ok\"}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            s.createContext("/-/healthy", ex -> {                 // Prometheus (profil obs), seul présent ici
                byte[] b = "Prometheus Server is Healthy.".getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            s.createContext("/health/ready", ex -> {              // Keycloak, port de management
                byte[] b = "{\"status\": \"UP\", \"checks\": []}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            s.createContext("/", ex -> {
                RECUS.add(ex.getRequestMethod() + " " + ex.getRequestURI() + " id="
                        + ex.getRequestHeaders().getFirst("X-Correlation-Id"));
                byte[] b = ("{\"chemin\":\"" + ex.getRequestURI().getPath() + "\"}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry r) {
        String uri = "http://127.0.0.1:" + STUB.getAddress().getPort();
        for (String s : PlatformStatusController.SERVICES) {
            r.add("spring.cloud.discovery.client.simple.instances." + s + "[0].uri", () -> uri);
        }
        r.add("ecosense.rabbitmq.management-url", () -> uri);
        r.add("ecosense.rabbitmq.password", () -> "mot-de-passe-de-test");
        r.add("ecosense.keycloak.health-url", () -> uri + "/health/ready");
        r.add("ecosense.observability.prometheus-url", () -> uri + "/-/healthy");
        // grafana et zipkin : hôtes introuvables (profil obs inactif) -> absents de la réponse
        r.add("ecosense.observability.grafana-url", () -> "http://grafana.introuvable.invalid:3000/api/health");
        r.add("ecosense.observability.zipkin-url", () -> "http://zipkin.introuvable.invalid:9411/health");
    }

    @AfterAll
    static void arreter() {
        STUB.stop(0);
    }

    @Autowired
    private WebTestClient web;

    @BeforeEach
    void vider() {
        RECUS.clear();
    }

    @Test
    void routesPubliquesVersLesServices() {
        for (String chemin : List.of("/api/data/imports", "/api/observations?capteurCode=JENA-01&heures=3",
                "/api/capteurs", "/api/predictions/values", "/api/alerts", "/api/alerts/stats", "/api/rules")) {
            web.get().uri(chemin).exchange().expectStatus().isOk();
        }
        web.put().uri("/api/alerts/1/ack").exchange().expectStatus().isOk();
        web.post().uri("/api/predictions/batch").exchange().expectStatus().isOk();
        assertThat(RECUS).hasSize(9).anyMatch(l -> l.startsWith("GET /api/observations?capteurCode=JENA-01&heures=3"));
    }

    @Test
    void appelsInternesEtAiInferenceNonRoutes() {
        web.post().uri("/api/alerts/evaluate").exchange().expectStatus().isNotFound();
        web.post().uri("/api/alerts/reevaluate?debut=2016-01-01T00:00:00&fin=2016-01-02T00:00:00")
                .exchange().expectStatus().isNotFound();
        web.post().uri("/predict").exchange().expectStatus().isNotFound();
        web.post().uri("/predict/batch").exchange().expectStatus().isNotFound();
        web.get().uri("/health").exchange().expectStatus().isNotFound();
        assertThat(RECUS).isEmpty();
    }

    @Test
    void correlationIdAjouteOuConserve() {
        web.get().uri("/api/alerts").exchange().expectStatus().isOk()
                .expectHeader().value(CorrelationIdFilter.HEADER, id -> assertThat(id).hasSize(36));
        web.get().uri("/api/alerts").header(CorrelationIdFilter.HEADER, "demo-42").exchange()
                .expectHeader().valueEquals(CorrelationIdFilter.HEADER, "demo-42");
        assertThat(RECUS).hasSize(2);
        assertThat(RECUS.get(0)).matches(".* id=[0-9a-f-]{36}");
        assertThat(RECUS.get(1)).endsWith(" id=demo-42");
    }

    @Test
    void corsPourLeTableauDeBord() {
        web.options().uri("/api/alerts").header("Origin", "http://localhost:3000")
                .header("Access-Control-Request-Method", "GET").exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:3000");
        web.method(HttpMethod.OPTIONS).uri("/api/alerts").header("Origin", "http://ailleurs.example")
                .header("Access-Control-Request-Method", "GET").exchange()
                .expectStatus().isForbidden();
    }

    @Test
    void etatDeLaPlateforme() {
        web.get().uri("/api/platform/status").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.ai-inference").isEqualTo("UP")
                .jsonPath("$.observation-service").isEqualTo("UP")
                .jsonPath("$.rabbitmq").isEqualTo("UP")
                .jsonPath("$.keycloak").isEqualTo("UP")
                .jsonPath("$.prometheus").isEqualTo("UP")          // profil obs : présent si son hôte est résolu
                .jsonPath("$.grafana").doesNotExist()
                .jsonPath("$.zipkin").doesNotExist();
        String attendu = "Basic " + java.util.Base64.getEncoder()
                .encodeToString("api-gateway:mot-de-passe-de-test".getBytes(StandardCharsets.UTF_8));
        assertThat(RECUS_RABBIT).contains(attendu);
        assertThat(RECUS).isEmpty();                                   // rien n'a été routé vers les services
    }
}

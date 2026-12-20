package ma.emsi.ecosense.alert.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.ecosense.alert.client.ObservationClient;
import ma.emsi.ecosense.alert.client.PredictionClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Appels OpenFeign du service d'alerte (vers observation-service et prediction-service) avec un jeton client
 * credentials, y compris hors requête HTTP (thread de fond, comme un consommateur RabbitMQ).
 */
@SpringBootTest(properties = {"ecosense.security.enabled=true",
        "spring.security.oauth2.client.registration.ecosense-services.client-secret=secret-de-test"})
@ActiveProfiles("test")
class FeignOAuth2InterceptorTest {

    private static final List<String> APPELS = new CopyOnWriteArrayList<>();
    private static final List<String> DEMANDES_JETON = new CopyOnWriteArrayList<>();
    private static final HttpServer STUB = demarrer();

    private static HttpServer demarrer() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/token", ex -> {
                DEMANDES_JETON.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                repondre(ex, "{\"access_token\":\"jeton-alerte\",\"token_type\":\"Bearer\",\"expires_in\":300}");
            });
            s.createContext("/api/", ex -> {
                APPELS.add(ex.getRequestURI().getPath() + " | " + ex.getRequestHeaders().getFirst("Authorization"));
                repondre(ex, "[]");
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void repondre(HttpExchange ex, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry r) {
        String uri = "http://127.0.0.1:" + STUB.getAddress().getPort();
        for (String s : List.of("observation-service", "prediction-service")) {
            r.add("spring.cloud.discovery.client.simple.instances." + s + "[0].uri", () -> uri);
        }
        r.add("ecosense.keycloak.token-uri", () -> uri + "/token");
    }

    @AfterAll
    static void arreter() {
        STUB.stop(0);
    }

    @Autowired
    private ObservationClient observations;
    @Autowired
    private PredictionClient predictions;

    @Test
    void jetonServiceSurLesDeuxClients_horsRequeteHttp() throws Exception {
        LocalDateTime t = LocalDateTime.of(2016, 1, 1, 0, 0);
        CompletableFuture.runAsync(() -> {                         // aucun contexte de requête ni de sécurité
            observations.intervalle("JENA-01", t, t.plusDays(1));
            predictions.valeurs("JENA-01", t, t.plusDays(1), 1);
        }).get();
        assertThat(DEMANDES_JETON).hasSize(1).allMatch(c -> c.contains("grant_type=client_credentials"));
        assertThat(APPELS).containsExactly("/api/observations | Bearer jeton-alerte",
                "/api/predictions/values | Bearer jeton-alerte");
    }
}

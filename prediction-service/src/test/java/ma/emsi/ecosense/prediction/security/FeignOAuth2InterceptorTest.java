package ma.emsi.ecosense.prediction.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.ecosense.prediction.client.AiClient;
import ma.emsi.ecosense.prediction.client.ObservationClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Appels OpenFeign avec un jeton client credentials : le point de jeton Keycloak, observation-service et
 * ai-inference sont simulés par un serveur local. Vérifie l'authentification du client ecosense-services, l'en-tête
 * Bearer sur chaque appel, la mise en cache du jeton et son renouvellement avant expiration.
 */
@SpringBootTest(properties = {"ecosense.security.enabled=true",
        "spring.security.oauth2.client.registration.ecosense-services.client-secret=secret-de-test"})
@ActiveProfiles("test")
class FeignOAuth2InterceptorTest {

    private static final List<String> APPELS = new CopyOnWriteArrayList<>();
    private static final List<String> DEMANDES_JETON = new CopyOnWriteArrayList<>();
    private static final AtomicInteger NUMERO = new AtomicInteger();
    private static volatile int expiresIn = 300;
    private static final HttpServer STUB = demarrer();

    private static HttpServer demarrer() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/token", ex -> {
                String corps = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                DEMANDES_JETON.add(ex.getRequestHeaders().getFirst("Authorization") + " | " + corps);
                repondre(ex, "{\"access_token\":\"jeton-service-" + NUMERO.incrementAndGet()
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":" + expiresIn + "}");
            });
            s.createContext("/api/observations", ex -> {
                APPELS.add("observations | " + ex.getRequestHeaders().getFirst("Authorization"));
                repondre(ex, "[]");
            });
            s.createContext("/predict", ex -> {
                APPELS.add("predict | " + ex.getRequestHeaders().getFirst("Authorization"));
                repondre(ex, "{\"model\":\"gru\",\"issued_at\":\"2016-06-03T23:00:00\",\"latency_ms\":{},\"predictions\":[]}");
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
        for (String s : List.of("observation-service", "ai-inference")) {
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
    private AiClient ai;
    @Autowired
    private OAuth2AuthorizedClientService clients;

    @BeforeEach
    void init() {
        clients.removeAuthorizedClient(FeignOAuth2Config.REGISTRATION, "prediction-service");   // cache vide
        APPELS.clear();
        DEMANDES_JETON.clear();
        expiresIn = 300;
    }

    @Test
    void jetonClientCredentials_surChaqueAppel_misEnCache() {
        observations.fenetre("JENA-01", 72, null);
        observations.fenetre("JENA-01", 72, null);
        ai.predict(new AiDtos.PredictRequest("gru", List.of()));

        assertThat(DEMANDES_JETON).hasSize(1);                       // un seul appel au point de jeton
        String basic = "Basic " + Base64.getEncoder()
                .encodeToString("ecosense-services:secret-de-test".getBytes(StandardCharsets.UTF_8));
        assertThat(DEMANDES_JETON.get(0)).startsWith(basic + " | ").contains("grant_type=client_credentials");
        String jeton = "Bearer jeton-service-" + NUMERO.get();
        assertThat(APPELS).containsExactly("observations | " + jeton, "observations | " + jeton, "predict | " + jeton);
    }

    @Test
    void jetonRedemandeQuandIlExpireDansMoinsDe60s() {
        expiresIn = 30;                                              // sous la marge de 60 s : considéré expiré
        observations.fenetre("JENA-01", 72, null);
        observations.fenetre("JENA-01", 72, null);
        assertThat(DEMANDES_JETON).hasSize(2);
        assertThat(APPELS.get(0)).isNotEqualTo(APPELS.get(1));       // deux jetons différents
    }
}

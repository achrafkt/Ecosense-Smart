package ma.emsi.ecosense.prediction.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import ma.emsi.ecosense.prediction.service.PredictionService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Vrais jetons RS256 vérifiés par le décodeur JWT de Spring Boot (JWKS servi localement) : le service exige
 * l'audience ecosense-api (spring.security.oauth2.resourceserver.jwt.audiences), en plus de l'émetteur.
 */
@SpringBootTest(properties = "ecosense.security.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PredictionJwtAudienceTest {

    private static final String ISSUER = "http://localhost:8180/realms/ecosense";
    private static final RSAKey CLE = cle();
    private static final HttpServer JWKS = serveurJwks();

    @MockBean
    private PredictionService service;
    @Autowired
    private MockMvc mvc;

    private static RSAKey cle() {
        try {
            return new RSAKeyGenerator(2048).keyID("kc-1").generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer serveurJwks() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            byte[] corps = new JWKSet(CLE.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            s.createContext("/certs", ex -> {
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, corps.length);
                ex.getResponseBody().write(corps);
                ex.close();
            });
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry r) {
        r.add("ecosense.keycloak.jwk-set-uri", () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/certs");
        r.add("ecosense.keycloak.issuer", () -> ISSUER);
    }

    @AfterAll
    static void arreter() {
        JWKS.stop(0);
    }

    private static String jeton(List<String> audience) throws JOSEException {
        Instant maintenant = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(ISSUER).audience(audience).subject("u-1").claim("preferred_username", "operateur")
                .issueTime(Date.from(maintenant)).expirationTime(Date.from(maintenant.plusSeconds(300)))
                .claim("realm_access", Map.of("roles", List.of("OPERATEUR")))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("kc-1").build(), claims);
        jwt.sign(new RSASSASigner(CLE));
        return jwt.serialize();
    }

    private int statut(String jeton) throws Exception {
        return mvc.perform(get("/api/predictions").header("Authorization", "Bearer " + jeton))
                .andReturn().getResponse().getStatus();
    }

    @Test
    void audienceEcosenseApi_200() throws Exception {
        assertThat(statut(jeton(List.of("ecosense-api", "account")))).isEqualTo(200);
    }

    @Test
    void sansAudienceOuAutreAudience_401() throws Exception {
        assertThat(statut(jeton(null))).isEqualTo(401);
        assertThat(statut(jeton(List.of("account")))).isEqualTo(401);
    }
}

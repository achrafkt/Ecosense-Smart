package ma.emsi.ecosense.gateway.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Vrais jetons signés (RS256), clés publiées par un JWKS local à la place de Keycloak : la passerelle vérifie la
 * signature, l'émetteur (http://localhost:8180/realms/ecosense), l'audience (ecosense-api) et l'expiration, puis relaie
 * le jeton au service.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability(tracing = false)   // export Prometheus actif (désactivé par défaut en test)
class GatewayJwtValidationTest {

    private static final String ISSUER = "http://localhost:8180/realms/ecosense";
    private static final ServicesSimules SERVICES = new ServicesSimules();
    private static final RSAKey CLE = genererCle("kc-1");
    private static final RSAKey AUTRE_CLE = genererCle("kc-1");          // même kid, autre paire de clés

    static {
        SERVICES.jwks = new JWKSet(CLE.toPublicJWK()).toString();
    }

    private static RSAKey genererCle(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final List<String> AUDIENCE = List.of("ecosense-api", "account");

    private static String jeton(RSAKey cle, String emetteur, Instant expiration, String... roles) throws JOSEException {
        return jeton(cle, emetteur, AUDIENCE, expiration, roles);
    }

    private static String jeton(RSAKey cle, String emetteur, List<String> audience, Instant expiration, String... roles)
            throws JOSEException {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(emetteur).audience(audience).subject("u-1").claim("preferred_username", "operateur")
                .issueTime(Date.from(expiration.minusSeconds(300))).expirationTime(Date.from(expiration))
                .claim("realm_access", Map.of("roles", List.of(roles)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(cle.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(cle));
        return jwt.serialize();
    }

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry r) {
        r.add("spring.cloud.discovery.client.simple.instances.environment-alert-service[0].uri", SERVICES::uri);
        r.add("ecosense.keycloak.jwk-set-uri", () -> SERVICES.uri() + "/certs");
        r.add("ecosense.keycloak.issuer", () -> ISSUER);
    }

    @AfterAll
    static void arreter() {
        SERVICES.arreter();
    }

    @Autowired
    private WebTestClient web;
    @LocalManagementPort
    private int portManagement;

    @BeforeEach
    void vider() {
        SERVICES.recus.clear();
    }

    @Test
    void jetonValide_200_etRelayeTelQuel() throws Exception {
        String j = jeton(CLE, ISSUER, Instant.now().plusSeconds(300), "OPERATEUR");
        web.get().uri("/api/alerts").headers(h -> h.setBearerAuth(j)).exchange().expectStatus().isOk();
        assertThat(SERVICES.recus).containsExactly("GET /api/alerts | Bearer " + j);
    }

    @Test
    void jetonValideMaisRoleInsuffisant_403() throws Exception {
        String j = jeton(CLE, ISSUER, Instant.now().plusSeconds(300), "OPERATEUR");
        web.post().uri("/api/data/import").headers(h -> h.setBearerAuth(j)).exchange().expectStatus().isForbidden();
        assertThat(SERVICES.recus).isEmpty();
    }

    @Test
    void emetteurInattenduExpireOuMalSigne_401() throws Exception {
        Instant dans5min = Instant.now().plusSeconds(300);
        for (String j : List.of(
                jeton(CLE, "http://keycloak:8080/realms/ecosense", dans5min, "ADMIN"),   // émetteur des conteneurs
                jeton(CLE, ISSUER, Instant.now().minusSeconds(120), "ADMIN"),            // expiré (au-delà de 60 s)
                jeton(AUTRE_CLE, ISSUER, dans5min, "ADMIN"),                              // signature invalide
                jeton(CLE, ISSUER, List.of("account"), dans5min, "ADMIN"),               // audience inattendue
                jeton(CLE, ISSUER, null, dans5min, "ADMIN"),                             // sans audience
                "pas-un-jwt")) {
            web.get().uri("/api/alerts").headers(h -> h.setBearerAuth(j)).exchange()
                    .expectStatus().isUnauthorized()
                    .expectHeader().value("WWW-Authenticate", v -> assertThat(v).startsWith("Bearer error=\"invalid_token\""));
        }
        assertThat(SERVICES.recus).isEmpty();
    }

    @Test
    void metriquesSurLePortDeManagement_sansJeton_avecLatenceParRoute() throws Exception {
        String j = jeton(CLE, ISSUER, Instant.now().plusSeconds(300), "OPERATEUR");
        web.get().uri("/api/alerts").headers(h -> h.setBearerAuth(j)).exchange().expectStatus().isOk();
        WebTestClient management = WebTestClient.bindToServer().baseUrl("http://localhost:" + portManagement).build();
        management.get().uri("/actuator/health").exchange().expectStatus().isOk();
        management.get().uri("/actuator/prometheus").exchange().expectStatus().isOk()
                .expectBody(String.class).value(corps -> assertThat(corps)
                        .contains("spring_cloud_gateway_requests_seconds_bucket")
                        .contains("routeId=\"environment-alert-service\""));
    }
}

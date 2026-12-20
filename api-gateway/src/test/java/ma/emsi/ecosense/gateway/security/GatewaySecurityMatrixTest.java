package ma.emsi.ecosense.gateway.security;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;

/**
 * Matrice des droits de la passerelle : 401 sans jeton, 403 si le rôle manque, 200 sinon (la requête atteint
 * alors le service simulé, avec le jeton relayé). Jetons simulés par mockJwt() avec le claim realm_access.roles,
 * convertis par KeycloakRoles comme en production.
 */
@SpringBootTest
class GatewaySecurityMatrixTest {

    private static final ServicesSimules SERVICES = new ServicesSimules();

    /** Routes OPERATEUR (lecture, prévision à la demande, acquittement). */
    private static final List<Object[]> OPERATEUR = List.of(
            new Object[]{HttpMethod.GET, "/api/observations?capteurCode=JENA-01"},
            new Object[]{HttpMethod.GET, "/api/observations/1"},
            new Object[]{HttpMethod.GET, "/api/capteurs"},
            new Object[]{HttpMethod.GET, "/api/predictions"},
            new Object[]{HttpMethod.GET, "/api/predictions/7"},
            new Object[]{HttpMethod.GET, "/api/predictions/values?debut=2016-01-01T00:00:00&fin=2016-01-02T00:00:00"},
            new Object[]{HttpMethod.GET, "/api/alerts"},
            new Object[]{HttpMethod.GET, "/api/alerts/3"},
            new Object[]{HttpMethod.GET, "/api/alerts/stats"},
            new Object[]{HttpMethod.GET, "/api/rules"},
            new Object[]{HttpMethod.POST, "/api/predictions"},
            new Object[]{HttpMethod.PUT, "/api/alerts/3/ack"});

    /** Routes réservées à ADMIN. */
    private static final List<Object[]> ADMIN = List.of(
            new Object[]{HttpMethod.POST, "/api/data/import"},
            new Object[]{HttpMethod.GET, "/api/data/imports"},
            new Object[]{HttpMethod.POST, "/api/predictions/batch?debut=2016-01-01T00:00:00&fin=2016-01-02T00:00:00"},
            new Object[]{HttpMethod.PUT, "/api/rules/2"},
            new Object[]{HttpMethod.POST, "/api/rules/reload"});

    /** Routes qu'aucun utilisateur n'atteint par la passerelle. */
    private static final List<Object[]> INTERDITES = List.of(
            new Object[]{HttpMethod.POST, "/api/alerts/evaluate"},
            new Object[]{HttpMethod.POST, "/api/alerts/reevaluate"},
            new Object[]{HttpMethod.DELETE, "/api/alerts/3"},
            new Object[]{HttpMethod.POST, "/api/observations"},
            new Object[]{HttpMethod.POST, "/predict"});

    @DynamicPropertySource
    static void proprietes(DynamicPropertyRegistry r) {
        for (String s : List.of("observation-service", "prediction-service", "environment-alert-service",
                "ai-inference")) {
            r.add("spring.cloud.discovery.client.simple.instances." + s + "[0].uri", SERVICES::uri);
        }
        r.add("ecosense.rabbitmq.management-url", SERVICES::uri);
        r.add("ecosense.keycloak.health-url", () -> SERVICES.uri() + "/health/ready");
        r.add("ecosense.keycloak.jwk-set-uri", () -> SERVICES.uri() + "/certs");
    }

    @AfterAll
    static void arreter() {
        SERVICES.arreter();
    }

    @Autowired
    private ApplicationContext contexte;
    private WebTestClient web;

    @BeforeEach
    void init() {
        web = WebTestClient.bindToApplicationContext(contexte).apply(springSecurity()).configureClient().build();
        SERVICES.recus.clear();
    }

    private WebTestClient avecRoles(String... roles) {
        return web.mutateWith(mockJwt()
                .jwt(j -> j.tokenValue("jeton-" + String.join("-", roles)).claim("preferred_username", "test")
                        .claim("realm_access", Map.of("roles", List.of(roles))))
                .authorities(new KeycloakRoles()));
    }

    private static void verifier(WebTestClient client, List<Object[]> routes, HttpStatus attendu) {
        for (Object[] r : routes) {
            client.method((HttpMethod) r[0]).uri((String) r[1]).exchange()
                    .expectStatus().value(code -> assertThat(code).as(r[0] + " " + r[1]).isEqualTo(attendu.value()));
        }
    }

    @Test
    void sansJeton_401_saufEtatDeLaPlateforme() {
        verifier(web, OPERATEUR, HttpStatus.UNAUTHORIZED);
        verifier(web, ADMIN, HttpStatus.UNAUTHORIZED);
        web.get().uri("/api/alerts").exchange().expectStatus().isUnauthorized()
                .expectHeader().valueEquals("WWW-Authenticate", "Bearer");
        assertThat(SERVICES.recus).isEmpty();                           // rien n'a atteint les services
        // actuator sur le port de management (8090, non publié) : rien sur le port public de la passerelle
        web.get().uri("/actuator/prometheus").exchange().expectStatus().isNotFound();
        web.get().uri("/api/platform/status").exchange().expectStatus().isOk()   // interroge keycloak et rabbitmq
                .expectBody().jsonPath("$.keycloak").exists().jsonPath("$.rabbitmq").exists();
    }

    @Test
    void operateur_200SurSesRoutes_403SurLesRoutesAdmin() {
        WebTestClient op = avecRoles("OPERATEUR");
        verifier(op, OPERATEUR, HttpStatus.OK);
        verifier(op, ADMIN, HttpStatus.FORBIDDEN);
        verifier(op, INTERDITES, HttpStatus.FORBIDDEN);
        assertThat(SERVICES.recus).hasSize(OPERATEUR.size())
                .allMatch(l -> l.endsWith("| Bearer jeton-OPERATEUR"));     // jeton relayé aux services
    }

    @Test
    void admin_200PartoutSaufRoutesInternes_compositeOperateurInclus() {
        WebTestClient admin = avecRoles("ADMIN");                       // ADMIN seul : OPERATEUR déduit
        verifier(admin, OPERATEUR, HttpStatus.OK);
        verifier(admin, ADMIN, HttpStatus.OK);
        verifier(admin, INTERDITES, HttpStatus.FORBIDDEN);
        assertThat(SERVICES.recus).hasSize(OPERATEUR.size() + ADMIN.size())
                .contains("POST /api/data/import | Bearer jeton-ADMIN");
    }

    @Test
    void service_ouSansRole_403() {
        verifier(avecRoles("SERVICE"), OPERATEUR, HttpStatus.FORBIDDEN);
        verifier(avecRoles(), List.of(OPERATEUR.get(0), ADMIN.get(0)), HttpStatus.FORBIDDEN);
        assertThat(SERVICES.recus).isEmpty();
    }
}

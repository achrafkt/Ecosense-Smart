package ma.emsi.ecosense.alert.security;

import ma.emsi.ecosense.alert.service.AlertService;
import ma.emsi.ecosense.alert.service.RuleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Matrice des droits d'environment-alert-service (@PreAuthorize) ; /api/alerts/evaluate et /reevaluate exigent
 * SERVICE (ADMIN ne suffit pas). AlertService et RuleService simulés.
 */
@SpringBootTest(properties = "ecosense.security.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AlertSecurityTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private AlertService alertes;
    @MockBean
    private RuleService regles;

    private static RequestPostProcessor roles(String... roles) {
        return jwt().jwt(j -> j.claim("preferred_username", "test").claim("realm_access", Map.of("roles", List.of(roles))))
                .authorities(new KeycloakRoles());
    }

    private static final List<Supplier<MockHttpServletRequestBuilder>> OPERATEUR = List.of(
            () -> get("/api/alerts"), () -> get("/api/alerts/3"), () -> get("/api/alerts/stats"),
            () -> put("/api/alerts/3/ack"), () -> get("/api/rules"));
    private static final List<Supplier<MockHttpServletRequestBuilder>> ADMIN = List.of(
            () -> put("/api/rules/2").contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"),
            () -> post("/api/rules/reload"));
    private static final List<Supplier<MockHttpServletRequestBuilder>> SERVICE = List.of(
            () -> post("/api/alerts/evaluate").contentType(MediaType.APPLICATION_JSON).content("[]"),
            () -> post("/api/alerts/reevaluate").param("debut", "2016-01-01T00:00:00").param("fin", "2016-01-02T00:00:00"));

    private void verifier(List<Supplier<MockHttpServletRequestBuilder>> routes, RequestPostProcessor jeton, int attendu)
            throws Exception {
        for (var r : routes) {
            MockHttpServletRequestBuilder req = r.get();
            int code = mvc.perform(jeton == null ? req : req.with(jeton)).andReturn().getResponse().getStatus();
            assertThat(code).as(req.toString()).isEqualTo(attendu);
        }
    }

    @Test
    void sansJeton_401() throws Exception {
        verifier(OPERATEUR, null, 401);
        verifier(ADMIN, null, 401);
        verifier(SERVICE, null, 401);
    }

    @Test
    void operateur() throws Exception {
        verifier(OPERATEUR, roles("OPERATEUR"), 200);
        verifier(ADMIN, roles("OPERATEUR"), 403);
        verifier(SERVICE, roles("OPERATEUR"), 403);
    }

    @Test
    void admin_reglesModifiables_maisPasLesAppelsInternes() throws Exception {
        verifier(OPERATEUR, roles("ADMIN"), 200);
        verifier(ADMIN, roles("ADMIN"), 200);
        verifier(SERVICE, roles("ADMIN"), 403);
    }

    @Test
    void service_evaluateEtReevaluate200_rienDAutre() throws Exception {
        verifier(SERVICE, roles("SERVICE"), 200);
        verifier(OPERATEUR, roles("SERVICE"), 403);
        verifier(ADMIN, roles("SERVICE"), 403);
    }

    @Test
    void actuatorHealthPublic() throws Exception {
        int code = mvc.perform(get("/actuator/health")).andReturn().getResponse().getStatus();
        assertThat(code).isNotIn(401, 403);
    }
}

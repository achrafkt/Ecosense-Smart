package ma.emsi.ecosense.prediction.security;

import ma.emsi.ecosense.prediction.service.PredictionService;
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

/** Matrice des droits de prediction-service (@PreAuthorize) ; PredictionService simulé. */
@SpringBootTest(properties = "ecosense.security.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PredictionSecurityTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private PredictionService service;

    private static RequestPostProcessor roles(String... roles) {
        return jwt().jwt(j -> j.claim("preferred_username", "test").claim("realm_access", Map.of("roles", List.of(roles))))
                .authorities(new KeycloakRoles());
    }

    private static final Supplier<MockHttpServletRequestBuilder> PREVOIR = () -> post("/api/predictions")
            .contentType(MediaType.APPLICATION_JSON).content("{\"modele\":\"GRU\"}");
    private static final Supplier<MockHttpServletRequestBuilder> LOT = () -> post("/api/predictions/batch")
            .param("debut", "2016-01-01T00:00:00").param("fin", "2016-01-02T00:00:00");
    private static final Supplier<MockHttpServletRequestBuilder> VALEURS = () -> get("/api/predictions/values")
            .param("debut", "2016-01-01T00:00:00").param("fin", "2016-01-02T00:00:00");
    private static final List<Supplier<MockHttpServletRequestBuilder>> LECTURES = List.of(
            () -> get("/api/predictions"), () -> get("/api/predictions/7"));

    private int statut(MockHttpServletRequestBuilder req, RequestPostProcessor jeton) throws Exception {
        return mvc.perform(jeton == null ? req : req.with(jeton)).andReturn().getResponse().getStatus();
    }

    @Test
    void sansJeton_401() throws Exception {
        for (var r : List.of(PREVOIR, LOT, VALEURS, LECTURES.get(0), LECTURES.get(1))) {
            assertThat(statut(r.get(), null)).isEqualTo(401);
        }
    }

    @Test
    void operateur_prevision201_lecture200_lot403() throws Exception {
        assertThat(statut(PREVOIR.get(), roles("OPERATEUR"))).isEqualTo(201);
        for (var r : LECTURES) assertThat(statut(r.get(), roles("OPERATEUR"))).isEqualTo(200);
        assertThat(statut(VALEURS.get(), roles("OPERATEUR"))).isEqualTo(200);
        assertThat(statut(LOT.get(), roles("OPERATEUR"))).isEqualTo(403);
    }

    @Test
    void admin_lot200_etDroitsOperateur() throws Exception {
        assertThat(statut(LOT.get(), roles("ADMIN"))).isEqualTo(200);
        assertThat(statut(PREVOIR.get(), roles("ADMIN"))).isEqualTo(201);
        for (var r : LECTURES) assertThat(statut(r.get(), roles("ADMIN"))).isEqualTo(200);
    }

    @Test
    void service_valeurs200_pourLeServiceDAlerte_reste403() throws Exception {
        assertThat(statut(VALEURS.get(), roles("SERVICE"))).isEqualTo(200);
        assertThat(statut(PREVOIR.get(), roles("SERVICE"))).isEqualTo(403);
        assertThat(statut(LOT.get(), roles("SERVICE"))).isEqualTo(403);
        for (var r : LECTURES) assertThat(statut(r.get(), roles("SERVICE"))).isEqualTo(403);
    }

    @Test
    void actuatorHealthPublic() throws Exception {
        assertThat(statut(get("/actuator/health"), null)).isNotIn(401, 403);
    }
}

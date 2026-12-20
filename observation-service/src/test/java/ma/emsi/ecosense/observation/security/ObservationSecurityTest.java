package ma.emsi.ecosense.observation.security;

import ma.emsi.ecosense.observation.service.ImportResult;
import ma.emsi.ecosense.observation.service.ImportService;
import ma.emsi.ecosense.observation.service.ObservationQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * Matrice des droits d'observation-service (@PreAuthorize) : 401 sans jeton, 403 si le rôle manque, 200/201 sinon.
 * Les services métier sont simulés : seul le contrôle d'accès est testé.
 */
@SpringBootTest(properties = "ecosense.security.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ObservationSecurityTest {

    @Autowired
    private MockMvc mvc;
    @MockBean
    private ImportService importService;
    @MockBean
    private ObservationQueryService queries;

    @BeforeEach
    void init() throws Exception {
        when(importService.importCsv(any(), any(), any())).thenReturn(new ImportResult(null, List.of()));
    }

    private static RequestPostProcessor roles(String... roles) {
        return jwt().jwt(j -> j.claim("preferred_username", "test").claim("realm_access", Map.of("roles", List.of(roles))))
                .authorities(new KeycloakRoles());
    }

    private static final Supplier<MockHttpServletRequestBuilder> IMPORT = () -> multipart("/api/data/import")
            .file(new MockMultipartFile("file", "m.csv", "text/csv", "timestamp\n".getBytes()));
    private static final Supplier<MockHttpServletRequestBuilder> IMPORTS = () -> get("/api/data/imports");
    private static final List<Supplier<MockHttpServletRequestBuilder>> LECTURES = List.of(
            () -> get("/api/observations").param("capteurCode", "JENA-01"),
            () -> get("/api/observations/1"),
            () -> get("/api/capteurs"));

    private int statut(MockHttpServletRequestBuilder req, RequestPostProcessor jeton) throws Exception {
        return mvc.perform(jeton == null ? req : req.with(jeton)).andReturn().getResponse().getStatus();
    }

    @Test
    void sansJeton_401() throws Exception {
        assertThat(statut(IMPORT.get(), null)).isEqualTo(401);
        assertThat(statut(IMPORTS.get(), null)).isEqualTo(401);
        for (var r : LECTURES) assertThat(statut(r.get(), null)).isEqualTo(401);
    }

    @Test
    void operateur_lecture200_import403() throws Exception {
        for (var r : LECTURES) assertThat(statut(r.get(), roles("OPERATEUR"))).isEqualTo(200);
        assertThat(statut(IMPORT.get(), roles("OPERATEUR"))).isEqualTo(403);
        assertThat(statut(IMPORTS.get(), roles("OPERATEUR"))).isEqualTo(403);
    }

    @Test
    void admin_import201_historique200_lecture200() throws Exception {
        assertThat(statut(IMPORT.get(), roles("ADMIN"))).isEqualTo(201);       // ADMIN seul : OPERATEUR déduit
        assertThat(statut(IMPORTS.get(), roles("ADMIN"))).isEqualTo(200);
        for (var r : LECTURES) assertThat(statut(r.get(), roles("ADMIN"))).isEqualTo(200);
    }

    @Test
    void service_lecture200_pourOpenFeign_import403() throws Exception {
        for (var r : LECTURES) assertThat(statut(r.get(), roles("SERVICE"))).isEqualTo(200);
        assertThat(statut(IMPORT.get(), roles("SERVICE"))).isEqualTo(403);
        assertThat(statut(IMPORTS.get(), roles("SERVICE"))).isEqualTo(403);
        assertThat(statut(get("/api/capteurs").with(roles()), null)).isEqualTo(403);   // jeton sans rôle
    }

    @Test
    void actuatorHealthPublic() throws Exception {
        assertThat(statut(get("/actuator/health"), null)).isNotIn(401, 403);
    }
}

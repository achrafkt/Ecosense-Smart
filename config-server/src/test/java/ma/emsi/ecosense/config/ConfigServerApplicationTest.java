package ma.emsi.ecosense.config;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Sert le vrai dossier config-repo/ du dépôt (search-locations par défaut : ../config-repo/). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConfigServerApplicationTest {

    @Autowired
    private TestRestTemplate http;

    private JsonNode config(String app, String profil) {
        return http.getForObject("/" + app + "/" + profil, JsonNode.class);
    }

    @Test
    void chaqueServiceASaConfigurationDeBaseEtDocker() {
        for (String app : new String[]{"observation-service", "prediction-service", "environment-alert-service",
                "api-gateway"}) {
            JsonNode docker = config(app, "docker");
            assertThat(docker.get("name").asText()).isEqualTo(app);
            assertThat(docker.get("propertySources")).as(app).hasSizeGreaterThanOrEqualTo(2);
        }
    }

    @Test
    void parametresExternalises() {
        JsonNode pred = config("prediction-service", "docker").get("propertySources");
        assertThat(pred.toString()).contains("ecosense.batch.max-hours", "ECOSENSE_BATCH_MAXHOURS");
        JsonNode alert = config("environment-alert-service", "default").get("propertySources");
        assertThat(alert.toString()).contains("ecosense.alert.ecart-mode", "ECART_MODE");
    }
}

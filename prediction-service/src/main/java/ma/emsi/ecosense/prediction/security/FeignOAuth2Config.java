package ma.emsi.ecosense.prediction.security;

import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;

/**
 * Appels OpenFeign de service à service (observation-service, prediction-service, ai-inference) : chaque requête
 * porte un jeton client credentials du client Keycloak ecosense-services (rôle SERVICE).
 * <ul>
 *   <li>AuthorizedClientServiceOAuth2AuthorizedClientManager : utilisable hors requête HTTP (consommateurs
 *       RabbitMQ, tâches asynchrones), contrairement au gestionnaire lié à la requête servlet ;</li>
 *   <li>jeton mis en cache (OAuth2AuthorizedClientService en mémoire) et redemandé seulement quand il expire dans
 *       moins de 60 s (5 min de validité côté Keycloak : un appel au point de jeton toutes les ~4 min).</li>
 * </ul>
 * Le jeton de l'utilisateur n'est pas propagé : le service agit en son nom propre, avec le seul rôle SERVICE.
 */
@Configuration
@ConditionalOnProperty(name = "ecosense.security.enabled", havingValue = "true", matchIfMissing = true)
public class FeignOAuth2Config {

    public static final String REGISTRATION = "ecosense-services";

    @Bean
    public OAuth2AuthorizedClientManager serviceAuthorizedClientManager(ClientRegistrationRepository registrations,
                                                                        OAuth2AuthorizedClientService clients) {
        AuthorizedClientServiceOAuth2AuthorizedClientManager m =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, clients);
        m.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        return m;
    }

    @Bean
    public RequestInterceptor jetonServiceInterceptor(OAuth2AuthorizedClientManager manager,
                                                      @Value("${spring.application.name}") String service) {
        return template -> {
            OAuth2AuthorizedClient client = manager.authorize(
                    OAuth2AuthorizeRequest.withClientRegistrationId(REGISTRATION).principal(service).build());
            if (client == null) {
                throw new IllegalStateException("jeton client credentials indisponible (" + REGISTRATION + ")");
            }
            template.header(HttpHeaders.AUTHORIZATION, "Bearer " + client.getAccessToken().getTokenValue());
        };
    }
}

package ma.emsi.ecosense.gateway.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;

import static ma.emsi.ecosense.gateway.security.KeycloakRoles.ADMIN;
import static ma.emsi.ecosense.gateway.security.KeycloakRoles.OPERATEUR;

/**
 * La passerelle est un resource server JWT : jeton Keycloak exigé sur /api/** (401 sans jeton ou jeton invalide,
 * 403 si le rôle manque), sauf /api/platform/status. Matrice des droits :
 * <pre>
 * OPERATEUR : GET mesures, capteurs, prévisions, valeurs, alertes, stats, règles ; POST /api/predictions ;
 *             PUT /api/alerts/{id}/ack
 * ADMIN     : OPERATEUR + POST /api/data/import, GET /api/data/imports, POST /api/predictions/batch,
 *             PUT /api/rules/{id}, POST /api/rules/reload
 * </pre>
 * Toute autre route /api/** est refusée (dont /api/alerts/evaluate et /reevaluate, réservées aux services).
 * Les services appliquent la même matrice (@PreAuthorize) : la passerelle n'est pas la seule barrière.
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    static final String[] PUBLIC = {"/api/platform/status", "/actuator/health", "/actuator/health/**",
            "/actuator/prometheus"};

    @Bean
    @ConditionalOnProperty(name = "ecosense.security.enabled", havingValue = "true", matchIfMissing = true)
    public SecurityWebFilterChain securise(ServerHttpSecurity http) {
        JwtAuthenticationConverter jwt = new JwtAuthenticationConverter();
        jwt.setJwtGrantedAuthoritiesConverter(new KeycloakRoles());
        jwt.setPrincipalClaimName("preferred_username");
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .logout(ServerHttpSecurity.LogoutSpec::disable)
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS).permitAll()         // pré-vol CORS
                        .pathMatchers(PUBLIC).permitAll()
                        // ADMIN
                        .pathMatchers(HttpMethod.POST, "/api/data/import").hasRole(ADMIN)
                        .pathMatchers(HttpMethod.GET, "/api/data/imports").hasRole(ADMIN)
                        .pathMatchers(HttpMethod.POST, "/api/predictions/batch").hasRole(ADMIN)
                        .pathMatchers(HttpMethod.PUT, "/api/rules/*").hasRole(ADMIN)
                        .pathMatchers(HttpMethod.POST, "/api/rules/reload").hasRole(ADMIN)
                        // OPERATEUR (ADMIN l'inclut)
                        .pathMatchers(HttpMethod.GET, "/api/observations/**", "/api/capteurs/**",
                                "/api/predictions/**", "/api/alerts/**", "/api/rules/**").hasRole(OPERATEUR)
                        .pathMatchers(HttpMethod.POST, "/api/predictions").hasRole(OPERATEUR)
                        .pathMatchers(HttpMethod.PUT, "/api/alerts/*/ack").hasRole(OPERATEUR)
                        .anyExchange().denyAll())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(
                        new ReactiveJwtAuthenticationConverterAdapter(jwt))))
                .build();
    }

    /** ecosense.security.enabled=false : aucune vérification (tests existants, sans Keycloak). */
    @Bean
    @ConditionalOnProperty(name = "ecosense.security.enabled", havingValue = "false")
    public SecurityWebFilterChain ouvert(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }
}

package ma.emsi.ecosense.prediction.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Resource server JWT (Keycloak) : toute requête /api/** exige un jeton valide (401 sinon) ; les droits par route
 * sont posés par @PreAuthorize sur les contrôleurs (403 si le rôle manque), selon la même matrice que la passerelle.
 * Publics (réseau interne, port non publié) : actuator health, prometheus, circuitbreakers et retries, OpenAPI.
 * Les consommateurs RabbitMQ ne passent pas par HTTP : ils ne sont pas concernés.
 * ecosense.security.enabled=false (tests sans Keycloak) : voir {@link OpenSecurityConfig}.
 */
@Configuration
@ConditionalOnProperty(name = "ecosense.security.enabled", havingValue = "true", matchIfMissing = true)
@EnableMethodSecurity
public class SecurityConfig {

    static final String[] PUBLIC = {"/actuator/health", "/actuator/health/**", "/actuator/prometheus",
            "/actuator/circuitbreakers", "/actuator/circuitbreakers/**", "/actuator/retries", "/actuator/retries/**",
            "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/error"};

    @Bean
    public SecurityFilterChain securise(HttpSecurity http) throws Exception {
        JwtAuthenticationConverter jwt = new JwtAuthenticationConverter();
        jwt.setJwtGrantedAuthoritiesConverter(new KeycloakRoles());
        jwt.setPrincipalClaimName("preferred_username");
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers(PUBLIC).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(jwt)))
                .build();
    }
}

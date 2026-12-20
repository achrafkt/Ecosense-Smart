package ma.emsi.ecosense.observation.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * ecosense.security.enabled=false : aucune vérification ni @PreAuthorize (pas de @EnableMethodSecurity), pour faire
 * tourner les tests existants sans Keycloak.
 */
@Configuration
@ConditionalOnProperty(name = "ecosense.security.enabled", havingValue = "false")
public class OpenSecurityConfig {

    @Bean
    public SecurityFilterChain ouvert(HttpSecurity http) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(a -> a.anyRequest().permitAll())
                .build();
    }
}

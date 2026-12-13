package ma.emsi.ecosense.prediction.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Les appels sortants passent par OpenFeign (client/feign), résolus par Eureka. Ils encodent avec les
 * convertisseurs HTTP de Spring Boot, donc l'ObjectMapper de l'application : dates ISO-8601 et non tableaux
 * [aaaa,mm,jj,hh,mm], refusées par ai-inference.
 */
@Configuration
public class AppConfig implements WebMvcConfigurer {

    @Value("${ecosense.cors.allowed-origins:*}")
    private String[] allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**").allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS");
    }
}

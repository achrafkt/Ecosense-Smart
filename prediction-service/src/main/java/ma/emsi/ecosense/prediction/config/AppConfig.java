package ma.emsi.ecosense.prediction.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class AppConfig implements WebMvcConfigurer {

    @Value("${ecosense.cors.allowed-origins:*}")
    private String[] allowedOrigins;

    // Builder auto-configuré par Spring Boot : il reprend l'ObjectMapper de l'application
    // (dates ISO-8601 et non tableaux [aaaa,mm,jj,hh,mm], refusées par ai-inference).
    private static RestClient client(RestClient.Builder builder, String baseUrl, int readTimeoutMs) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(3_000);
        f.setReadTimeout(readTimeoutMs);
        return builder.clone().baseUrl(baseUrl).requestFactory(f).build();
    }

    @Bean
    public RestClient observationRestClient(RestClient.Builder builder,
                                            @Value("${ecosense.observation-service.url}") String url) {
        return client(builder, url, 60_000);
    }

    @Bean
    public RestClient aiRestClient(RestClient.Builder builder, @Value("${ecosense.ai-inference.url}") String url) {
        return client(builder, url, 300_000);   // le calcul en lot peut durer
    }

    @Bean
    public RestClient alertRestClient(RestClient.Builder builder, @Value("${ecosense.alert-service.url}") String url) {
        return client(builder, url, 300_000);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**").allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS");
    }
}

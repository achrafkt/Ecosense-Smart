package ma.emsi.ecosense.alert.config;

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

    private static RestClient client(String baseUrl) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(2_000);
        f.setReadTimeout(60_000);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(f).build();
    }

    @Bean
    public RestClient observationRestClient(@Value("${ecosense.observation-service.url}") String url) {
        return client(url);
    }

    @Bean
    public RestClient predictionRestClient(@Value("${ecosense.prediction-service.url}") String url) {
        return client(url);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**").allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS");
    }
}

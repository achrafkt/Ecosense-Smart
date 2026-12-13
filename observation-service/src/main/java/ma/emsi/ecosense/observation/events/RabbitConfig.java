package ma.emsi.ecosense.observation.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * observation-service ne fait que publier : il déclare (de façon idempotente) l'échange ecosense.events ;
 * files, liaisons et DLQ sont déclarées par leur consommateur, environment-alert-service.
 */
@Configuration
public class RabbitConfig {

    @Bean
    public TopicExchange ecosenseEvents() {
        return ExchangeBuilder.topicExchange(Events.EXCHANGE).durable(true).build();
    }

    /** JSON avec l'ObjectMapper de Spring Boot (dates ISO-8601), __TypeId__ = ecosense.event. */
    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        Jackson2JsonMessageConverter c = new Jackson2JsonMessageConverter(objectMapper);
        DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
        mapper.setIdClassMapping(Map.of(Events.TYPE_ID, EventEnvelope.class));
        c.setJavaTypeMapper(mapper);
        return c;
    }
}

package ma.emsi.ecosense.alert.events;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

import static ma.emsi.ecosense.alert.events.Events.*;

/**
 * Topologie RabbitMQ (déclaration idempotente par RabbitAdmin à la connexion) :
 * <pre>
 * ecosense.events (topic) --observation.validated------> alert.observations.q --(rejet)--> ecosense.dlx --> alert.observations.q.dlq
 *                         --prediction.batch.completed--> alert.predictions.q  --(rejet)--> ecosense.dlx --> alert.predictions.q.dlq
 *                         --alert.*---------------------> notification.q (sans consommateur, futur service ;
 *                                                         x-max-length=10000, x-overflow=drop-head)
 * </pre>
 * Consommateurs : 3 tentatives (backoff exponentiel 1 s x2), puis rejet sans remise en file -> DLQ.
 */
@Configuration
public class RabbitConfig {

    private static Queue fileAvecDlq(String nom) {
        return QueueBuilder.durable(nom).deadLetterExchange(DLX).deadLetterRoutingKey(nom).build();
    }

    /** Sans consommateur pour l'instant : bornée à 10 000 messages, les plus anciens sont supprimés au-delà. */
    static Queue notificationQueue() {
        return QueueBuilder.durable(Q_NOTIFICATIONS).maxLength(NOTIFICATION_MAX_LENGTH)
                .overflow(QueueBuilder.Overflow.dropHead).build();
    }

    @Bean
    public Declarables ecosenseTopology() {
        TopicExchange events = ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
        DirectExchange dlx = ExchangeBuilder.directExchange(DLX).durable(true).build();
        Queue obs = fileAvecDlq(Q_OBSERVATIONS);
        Queue pred = fileAvecDlq(Q_PREDICTIONS);
        Queue obsDlq = QueueBuilder.durable(Q_OBSERVATIONS + DLQ_SUFFIX).build();
        Queue predDlq = QueueBuilder.durable(Q_PREDICTIONS + DLQ_SUFFIX).build();
        Queue notif = notificationQueue();
        return new Declarables(events, dlx, obs, pred, obsDlq, predDlq, notif,
                BindingBuilder.bind(obs).to(events).with(OBSERVATION_VALIDATED),
                BindingBuilder.bind(pred).to(events).with(PREDICTION_BATCH_COMPLETED),
                BindingBuilder.bind(notif).to(events).with("alert.*"),
                BindingBuilder.bind(obsDlq).to(dlx).with(Q_OBSERVATIONS),
                BindingBuilder.bind(predDlq).to(dlx).with(Q_PREDICTIONS));
    }

    /**
     * JSON avec l'ObjectMapper de Spring Boot (dates ISO-8601). En réception, le type vient de la signature
     * du @RabbitListener (INFERRED) : pas de dépendance aux classes Java des autres services.
     */
    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        Jackson2JsonMessageConverter c = new Jackson2JsonMessageConverter(objectMapper);
        DefaultJackson2JavaTypeMapper mapper = new DefaultJackson2JavaTypeMapper();
        mapper.setIdClassMapping(Map.of(TYPE_ID, EventEnvelope.class));
        mapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.INFERRED);
        c.setJavaTypeMapper(mapper);
        return c;
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer, ConnectionFactory connectionFactory,
            @Value("${ecosense.events.retry.max-attempts:3}") int tentatives,
            @Value("${ecosense.events.retry.initial-interval-ms:1000}") long intervalle,
            @Value("${ecosense.events.retry.multiplier:2.0}") double multiplicateur,
            @Value("${ecosense.events.retry.max-interval-ms:10000}") long intervalleMax) {
        SimpleRabbitListenerContainerFactory f = new SimpleRabbitListenerContainerFactory();
        configurer.configure(f, connectionFactory);
        f.setDefaultRequeueRejected(false);
        f.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxAttempts(tentatives)
                .backOffOptions(intervalle, multiplicateur, intervalleMax)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build());
        return f;
    }
}

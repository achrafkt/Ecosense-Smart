package ma.emsi.ecosense.prediction.events;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Producteurs prediction.created / prediction.batch.completed, sans broker (RabbitTemplate simulé). */
class PredictionEventPublisherTest {

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private static final LocalDateTime T = LocalDateTime.of(2016, 6, 3, 23, 0);

    @Test
    @SuppressWarnings("unchecked")
    void previsionCreee() {
        new PredictionEventPublisher(rabbit, true).previsionCreee(
                new PredictionEvents.PrevisionCreee(12L, "JENA-01", "GRU", T, 68.5, "t-1"));
        ArgumentCaptor<Object> env = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<MessagePostProcessor> mpp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbit).convertAndSend(eq("ecosense.events"), eq("prediction.created"), env.capture(), mpp.capture());
        EventEnvelope<PredictionEvents.PredictionCreated> e = (EventEnvelope<PredictionEvents.PredictionCreated>) env.getValue();
        assertThat(e.type()).isEqualTo("prediction.created");
        assertThat(e.version()).isEqualTo(1);
        assertThat(e.source()).isEqualTo("prediction-service");
        assertThat(e.traceId()).isEqualTo("t-1");
        assertThat(e.payload()).isEqualTo(new PredictionEvents.PredictionCreated(12L, "JENA-01", "GRU", T, 68.5));
        Message m = mpp.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(m.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
    }

    @Test
    @SuppressWarnings("unchecked")
    void lotTermine() {
        new PredictionEventPublisher(rabbit, true).lotTermine(
                new PredictionEvents.LotTermine("JENA-01", "GRU", T, T.plusHours(2), 3, "t-2"));
        ArgumentCaptor<Object> env = ArgumentCaptor.forClass(Object.class);
        verify(rabbit).convertAndSend(eq("ecosense.events"), eq("prediction.batch.completed"), env.capture(),
                any(MessagePostProcessor.class));
        assertThat(((EventEnvelope<PredictionEvents.PredictionBatchCompleted>) env.getValue()).payload())
                .isEqualTo(new PredictionEvents.PredictionBatchCompleted("JENA-01", "GRU", T, T.plusHours(2), 3));
    }

    @Test
    void desactive_ouBrokerInjoignable_sansException() {
        new PredictionEventPublisher(rabbit, false).lotTermine(new PredictionEvents.LotTermine("J", "GRU", T, T, 1, "t"));
        verifyNoInteractions(rabbit);
        doThrow(new AmqpConnectException(new java.net.ConnectException("refused"))).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
        new PredictionEventPublisher(rabbit, true).lotTermine(new PredictionEvents.LotTermine("J", "GRU", T, T, 1, "t"));
    }
}

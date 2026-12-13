package ma.emsi.ecosense.observation.events;

import ma.emsi.ecosense.observation.dto.ObservationDto;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Producteur observation.validated, sans broker (RabbitTemplate simulé). */
class ObservationEventPublisherTest {

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);

    private static List<ObservationDto> mesures(int n) {
        List<ObservationDto> l = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            l.add(new ObservationDto((long) i, "JENA-01", LocalDateTime.of(2016, 1, 1, 0, 0).plusHours(i), 990.0, 2.0,
                    80.0, 7.3, 1.4, 4.6, 1270.0, 1.8, -1.2, 0.9, true));
        }
        return l;
    }

    @Test
    @SuppressWarnings("unchecked")
    void paquetsDe500_enveloppeEtMessagePersistant() {
        new ObservationEventPublisher(rabbit, true, 500)
                .importValide(new ObservationEvents.ImportValide("JENA-01", 3L, mesures(1201), "trace-7"));

        ArgumentCaptor<Object> env = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<MessagePostProcessor> mpp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbit, times(3)).convertAndSend(eq("ecosense.events"), eq("observation.validated"), env.capture(),
                mpp.capture());
        List<Integer> tailles = env.getAllValues().stream()
                .map(o -> ((EventEnvelope<ObservationEvents.ObservationValidated>) o).payload().observations().size())
                .toList();
        assertThat(tailles).containsExactly(500, 500, 201);

        EventEnvelope<ObservationEvents.ObservationValidated> e =
                (EventEnvelope<ObservationEvents.ObservationValidated>) env.getAllValues().get(2);
        assertThat(e.type()).isEqualTo("observation.validated");
        assertThat(e.version()).isEqualTo(1);
        assertThat(e.source()).isEqualTo("observation-service");
        assertThat(e.traceId()).isEqualTo("trace-7");
        assertThat(e.payload().capteurCode()).isEqualTo("JENA-01");
        assertThat(e.payload().importId()).isEqualTo(3L);
        assertThat(e.payload().observations().get(0).id()).isEqualTo(1000L);

        Message m = mpp.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(m.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(m.getMessageProperties().getMessageId()).isEqualTo(e.eventId().toString());
    }

    @Test
    void rienAPublier_desactive_ouBrokerInjoignable() {
        new ObservationEventPublisher(rabbit, true, 500)
                .importValide(new ObservationEvents.ImportValide("JENA-01", 1L, List.of(), "t"));
        new ObservationEventPublisher(rabbit, false, 500)
                .importValide(new ObservationEvents.ImportValide("JENA-01", 1L, mesures(3), "t"));
        verifyNoInteractions(rabbit);

        doThrow(new AmqpConnectException(new java.net.ConnectException("refused"))).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
        new ObservationEventPublisher(rabbit, true, 500)     // pas d'exception : l'import est déjà validé
                .importValide(new ObservationEvents.ImportValide("JENA-01", 1L, mesures(1200), "t"));
        verify(rabbit, times(1)).convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
    }
}

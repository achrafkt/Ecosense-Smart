package ma.emsi.ecosense.alert.events;

import ma.emsi.ecosense.alert.domain.*;
import ma.emsi.ecosense.alert.dto.AlerteDto;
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

/** Producteur alert.raised / alert.acknowledged, sans broker (RabbitTemplate simulé). */
class AlertEventPublisherTest {

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);

    private static AlerteDto alerte(StatutAlerte statut) {
        return new AlerteDto(5L, "JENA-01", LocalDateTime.of(2016, 7, 1, 15, 0), Variable.TEMPERATURE, "°C",
                TypeRegle.DEPASSEMENT_SEUIL, Severite.CRITIQUE, statut, 38.5, null, null, "seuil", 42L, null, 1L,
                LocalDateTime.now(), null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void alerteCreee_publieeSurEcosenseEvents_persistante() {
        new AlertEventPublisher(rabbit, true).alerteCreee(new AlertEvents.AlerteCreee(alerte(StatutAlerte.OUVERTE), "t-9"));

        ArgumentCaptor<Object> env = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<MessagePostProcessor> mpp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbit).convertAndSend(eq("ecosense.events"), eq("alert.raised"), env.capture(), mpp.capture());
        EventEnvelope<AlerteDto> e = (EventEnvelope<AlerteDto>) env.getValue();
        assertThat(e.type()).isEqualTo("alert.raised");
        assertThat(e.version()).isEqualTo(1);
        assertThat(e.source()).isEqualTo("environment-alert-service");
        assertThat(e.traceId()).isEqualTo("t-9");
        assertThat(e.eventId()).isNotNull();
        assertThat(e.occurredAt()).isNotNull();
        assertThat(e.payload().id()).isEqualTo(5L);

        Message m = mpp.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(m.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(m.getMessageProperties().getMessageId()).isEqualTo(e.eventId().toString());
    }

    @Test
    void acquittement_alertAcknowledged() {
        new AlertEventPublisher(rabbit, true).alerteAcquittee(
                new AlertEvents.AlerteAcquittee(alerte(StatutAlerte.ACQUITTEE), "t"));
        verify(rabbit).convertAndSend(eq("ecosense.events"), eq("alert.acknowledged"), any(Object.class),
                any(MessagePostProcessor.class));
    }

    @Test
    void desactive_ouBrokerInjoignable_sansExceptionPourLAppelant() {
        new AlertEventPublisher(rabbit, false).alerteCreee(new AlertEvents.AlerteCreee(alerte(StatutAlerte.OUVERTE), "t"));
        verifyNoInteractions(rabbit);

        doThrow(new AmqpConnectException(new java.net.ConnectException("refused"))).when(rabbit)
                .convertAndSend(anyString(), anyString(), any(Object.class), any(MessagePostProcessor.class));
        new AlertEventPublisher(rabbit, true).alerteCreee(new AlertEvents.AlerteCreee(alerte(StatutAlerte.OUVERTE), "t"));
    }
}

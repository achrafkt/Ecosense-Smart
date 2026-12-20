package ma.emsi.ecosense.alert.events;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Queue;

import static org.assertj.core.api.Assertions.assertThat;

class RabbitConfigTest {

    @Test
    void notificationQueueBorneeA10000MessagesAvecSuppressionDesPlusAnciens() {
        Queue q = RabbitConfig.notificationQueue();
        assertThat(q.getName()).isEqualTo("notification.q");
        assertThat(q.isDurable()).isTrue();
        assertThat(q.getArguments())
                .containsEntry("x-max-length", 10_000)
                .containsEntry("x-overflow", "drop-head")
                .doesNotContainKey("x-dead-letter-exchange");
    }
}

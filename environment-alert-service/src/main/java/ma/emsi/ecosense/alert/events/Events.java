package ma.emsi.ecosense.alert.events;

/** Noms de la topologie RabbitMQ (déclarée par RabbitConfig) et types d'événements. */
public final class Events {

    private Events() {
    }

    public static final String SOURCE = "environment-alert-service";

    public static final String EXCHANGE = "ecosense.events";        // topic, durable
    public static final String DLX = "ecosense.dlx";                // direct, durable

    public static final String OBSERVATION_VALIDATED = "observation.validated";
    public static final String PREDICTION_BATCH_COMPLETED = "prediction.batch.completed";
    public static final String ALERT_RAISED = "alert.raised";
    public static final String ALERT_ACKNOWLEDGED = "alert.acknowledged";

    public static final String Q_OBSERVATIONS = "alert.observations.q";
    public static final String Q_PREDICTIONS = "alert.predictions.q";
    public static final String Q_NOTIFICATIONS = "notification.q";   // sans consommateur (futur service)
    public static final int NOTIFICATION_MAX_LENGTH = 10_000;          // x-max-length, x-overflow=drop-head
    public static final String DLQ_SUFFIX = ".dlq";

    /** Identifiant de type (__TypeId__) commun aux services, à la place du nom de classe Java. */
    public static final String TYPE_ID = "ecosense.event";
}

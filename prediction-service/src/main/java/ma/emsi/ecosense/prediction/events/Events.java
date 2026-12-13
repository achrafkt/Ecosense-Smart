package ma.emsi.ecosense.prediction.events;

/** Noms RabbitMQ utilisés par prediction-service (topologie complète : environment-alert-service). */
public final class Events {

    private Events() {
    }

    public static final String SOURCE = "prediction-service";
    public static final String EXCHANGE = "ecosense.events";        // topic, durable
    public static final String PREDICTION_CREATED = "prediction.created";
    public static final String PREDICTION_BATCH_COMPLETED = "prediction.batch.completed";
    /** Identifiant de type (__TypeId__) commun aux services, à la place du nom de classe Java. */
    public static final String TYPE_ID = "ecosense.event";
}

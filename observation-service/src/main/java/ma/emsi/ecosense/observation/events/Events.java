package ma.emsi.ecosense.observation.events;

/** Noms RabbitMQ utilisés par observation-service (topologie complète : environment-alert-service). */
public final class Events {

    private Events() {
    }

    public static final String SOURCE = "observation-service";
    public static final String EXCHANGE = "ecosense.events";        // topic, durable
    public static final String OBSERVATION_VALIDATED = "observation.validated";
    /** Identifiant de type (__TypeId__) commun aux services, à la place du nom de classe Java. */
    public static final String TYPE_ID = "ecosense.event";
}

package ma.emsi.ecosense.observation.events;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

/**
 * traceId des événements émis : celui du message en cours de traitement (consommateur), sinon l'en-tête
 * X-Correlation-Id de la requête HTTP (ajouté par la passerelle), sinon un nouvel identifiant.
 */
public final class TraceContext {

    public static final String HEADER = "X-Correlation-Id";
    private static final ThreadLocal<String> COURANT = new ThreadLocal<>();

    private TraceContext() {
    }

    public static void set(String traceId) {
        COURANT.set(traceId);
    }

    public static void clear() {
        COURANT.remove();
    }

    public static String current() {
        String t = COURANT.get();
        if (t != null && !t.isBlank()) return t;
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a) {
            HttpServletRequest r = a.getRequest();
            String h = r.getHeader(HEADER);
            if (h != null && !h.isBlank()) return h;
        }
        return UUID.randomUUID().toString();
    }
}

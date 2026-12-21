package ma.emsi.ecosense.prediction.client;

import feign.FeignException;
import feign.RetryableException;

import java.net.SocketTimeoutException;
import java.util.function.Predicate;

/**
 * Erreurs d'une lecture GET qui justifient une nouvelle tentative (Resilience4j, retry-exception-predicate) :
 * service injoignable (connexion refusée, aucune instance dans Eureka) ou réponse 5xx. Pas de nouvelle tentative
 * sur un 4xx (requête invalide, capteur inconnu, droits) ni sur un délai de lecture dépassé (la requête est longue :
 * la répéter multiplierait l'attente).
 */
public class LectureRejouable implements Predicate<Throwable> {

    @Override
    public boolean test(Throwable t) {
        if (!(t instanceof FeignException e)) return false;
        if (e instanceof RetryableException) {
            for (Throwable c = e.getCause(); c != null; c = c.getCause()) {
                if (c instanceof SocketTimeoutException s && s.getMessage() != null
                        && s.getMessage().toLowerCase().contains("read")) return false;
            }
            return true;
        }
        return e.status() >= 500;
    }
}

package ma.emsi.ecosense.gateway.security;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Serveur HTTP local qui remplace les services (et Keycloak) dans les tests de la passerelle :
 * répond 200 et note « MÉTHODE chemin | Authorization » pour chaque requête routée.
 */
final class ServicesSimules {

    final List<String> recus = new CopyOnWriteArrayList<>();
    volatile String jwks = "{\"keys\":[]}";
    private final HttpServer serveur;

    ServicesSimules() {
        try {
            serveur = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        serveur.createContext("/certs", ex -> repondre(ex, jwks));
        serveur.createContext("/", ex -> {
            recus.add(ex.getRequestMethod() + " " + ex.getRequestURI().getPath() + " | "
                    + ex.getRequestHeaders().getFirst("Authorization"));
            repondre(ex, "{}");
        });
        serveur.start();
    }

    String uri() {
        return "http://127.0.0.1:" + serveur.getAddress().getPort();
    }

    void arreter() {
        serveur.stop(0);
    }

    private static void repondre(HttpExchange ex, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }
}

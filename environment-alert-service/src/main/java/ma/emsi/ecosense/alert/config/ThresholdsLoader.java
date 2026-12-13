package ma.emsi.ecosense.alert.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.ecosense.alert.domain.RegleAlerte;
import ma.emsi.ecosense.alert.domain.TypeRegle;
import ma.emsi.ecosense.alert.domain.Variable;
import ma.emsi.ecosense.alert.repository.RegleAlerteRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Crée les règles d'alerte à partir de alert_thresholds.json (exporté par le notebook v2, seuils calibrés
 * sur la VALIDATION). Au démarrage, uniquement si aucune règle n'existe ; POST /api/rules/reload force le rechargement.
 *
 * Mode d'écart (ecosense.alert.ecart-mode) :
 *  - QUANTILES (défaut) : résidu à 1 h hors [q0.5 %, q99.5 %] de la validation (règle B du notebook) ;
 *  - K_RMSE : |résidu à 1 h| > k x RMSE de validation (règle A).
 */
@Component
public class ThresholdsLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ThresholdsLoader.class);
    private static final Map<Variable, double[]> RANGES_DEFAUT = Map.of(
            Variable.TEMPERATURE, new double[]{-40, 50}, Variable.PRESSION, new double[]{900, 1060},
            Variable.HUMIDITE, new double[]{0, 100}, Variable.VENT, new double[]{0, 60});

    private final RegleAlerteRepository regles;
    private final ResourceLoader resources;
    private final ObjectMapper mapper;
    private final String path;
    private final String mode;

    public ThresholdsLoader(RegleAlerteRepository regles, ResourceLoader resources, ObjectMapper mapper,
                            @Value("${ecosense.thresholds.path:file:config/alert_thresholds.json}") String path,
                            @Value("${ecosense.alert.ecart-mode:QUANTILES}") String mode) {
        this.regles = regles;
        this.resources = resources;
        this.mapper = mapper;
        this.path = path;
        this.mode = mode;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (regles.count() == 0) charger();
    }

    @Transactional
    public List<RegleAlerte> recharger() {
        regles.deleteAllInBatch();
        return charger();
    }

    private List<RegleAlerte> charger() {
        JsonNode cfg = lire();
        List<RegleAlerte> out = new ArrayList<>();
        int flat = cfg.path("flatline_hours").asInt(6);
        boolean ecartDispo = cfg.has("residual_quantiles_1h") && cfg.has("rmse_val");
        if (!ecartDispo) {
            log.warn("{} : pas de seuils d'écart (fichier absent ou format v1). Régénérer avec le notebook v2.", path);
        }
        for (Variable v : Variable.values()) {
            JsonNode pr = cfg.path("physical_ranges").path(v.jsonKey());
            double[] d = RANGES_DEFAUT.get(v);
            out.add(new RegleAlerte(v, TypeRegle.PLAGE_PHYSIQUE, null, pr.path("min").asDouble(d[0]),
                    pr.path("max").asDouble(d[1]), null, "Plage physique admissible"));

            JsonNode ft = cfg.path("fixed_thresholds").path(v.jsonKey());
            if (!ft.isMissingNode() && (ft.has("min") || ft.has("max"))) {
                out.add(new RegleAlerte(v, TypeRegle.DEPASSEMENT_SEUIL, null, ft.has("min") ? ft.get("min").asDouble() : null,
                        ft.has("max") ? ft.get("max").asDouble() : null, null, "Seuil fixe de dépassement"));
            }

            if (ecartDispo) {
                if ("K_RMSE".equalsIgnoreCase(mode)) {
                    double k = cfg.path("k").asDouble(3);
                    double rmse = cfg.path("rmse_val").path(v.jsonKey()).path("1").asDouble(Double.NaN);
                    if (!Double.isNaN(rmse)) {
                        out.add(new RegleAlerte(v, TypeRegle.ECART_PREVISION, 1, -k * rmse, k * rmse, null,
                                "|mesure - prévision 1 h| > " + k + " x RMSE de validation"));
                    }
                } else {
                    JsonNode q = cfg.path("residual_quantiles_1h").path(v.jsonKey());
                    if (q.has("q005") && q.has("q995")) {
                        out.add(new RegleAlerte(v, TypeRegle.ECART_PREVISION, 1, q.get("q005").asDouble(),
                                q.get("q995").asDouble(), null, "Résidu à 1 h hors de [q0,5 % ; q99,5 %] de validation"));
                    }
                }
            }
            out.add(new RegleAlerte(v, TypeRegle.CAPTEUR_FIGE, null, null, null, flat,
                    flat + " valeurs horaires consécutives identiques"));
        }
        List<RegleAlerte> saved = regles.saveAll(out);
        log.info("{} règles d'alerte chargées depuis {} (mode d'écart {})", saved.size(), path, mode);
        return saved;
    }

    private JsonNode lire() {
        Resource r = resources.getResource(path);
        if (!r.exists()) {
            log.warn("Fichier de seuils introuvable : {} — règles par défaut", path);
            return mapper.createObjectNode();
        }
        try (InputStream in = r.getInputStream()) {
            return mapper.readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException("Fichier de seuils illisible : " + path, e);
        }
    }
}

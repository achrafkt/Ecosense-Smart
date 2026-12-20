package ma.emsi.ecosense.observation.web;

import ma.emsi.ecosense.observation.security.KeycloakRoles;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import ma.emsi.ecosense.observation.dto.CapteurDto;
import ma.emsi.ecosense.observation.dto.ObservationDto;
import ma.emsi.ecosense.observation.service.ObservationQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api")
public class ObservationController {

    private final ObservationQueryService queries;

    public ObservationController(ObservationQueryService queries) {
        this.queries = queries;
    }

    @Operation(summary = "Une mesure par identifiant")
    @GetMapping("/observations/{id}")
    @PreAuthorize(KeycloakRoles.OPERATEUR_OU_SERVICE)
    public ObservationDto get(@PathVariable Long id) {
        return queries.get(id);
    }

    @Operation(summary = "Série horaire d'un capteur : [debut, fin], ou les `heures` dernières heures jusqu'à `fin` (72 par défaut)")
    @GetMapping("/observations")
    @PreAuthorize(KeycloakRoles.OPERATEUR_OU_SERVICE)
    public List<ObservationDto> serie(
            @RequestParam(defaultValue = "JENA-01") String capteurCode,
            @RequestParam(required = false) Integer heures,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime debut,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fin) {
        return queries.serie(capteurCode, heures, debut, fin);
    }

    @Operation(summary = "Liste des capteurs")
    @GetMapping("/capteurs")
    @PreAuthorize(KeycloakRoles.OPERATEUR_OU_SERVICE)
    public List<CapteurDto> capteurs() {
        return queries.capteurs();
    }
}

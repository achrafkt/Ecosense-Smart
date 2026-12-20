package ma.emsi.ecosense.prediction.web;

import ma.emsi.ecosense.prediction.security.KeycloakRoles;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import ma.emsi.ecosense.prediction.domain.ModeleIA;
import ma.emsi.ecosense.prediction.dto.BatchResultDto;
import ma.emsi.ecosense.prediction.dto.PredictionRequestDto;
import ma.emsi.ecosense.prediction.dto.PredictionValueDto;
import ma.emsi.ecosense.prediction.dto.PrevisionDto;
import ma.emsi.ecosense.prediction.service.PredictionService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/predictions")
public class PredictionController {

    private final PredictionService service;

    public PredictionController(PredictionService service) {
        this.service = service;
    }

    @Operation(summary = "Prévision à partir des 72 dernières heures (modèle GRU ou TRANSFORMER)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public PrevisionDto predire(@RequestBody(required = false) PredictionRequestDto req) {
        return service.predire(req == null ? new PredictionRequestDto(null, null, null) : req);
    }

    @Operation(summary = "Prévisions en lot : une par heure d'émission de [debut, fin] ; si reevaluer, "
            + "prediction.batch.completed déclenche la réévaluation asynchrone des alertes")
    @PostMapping("/batch")
    @PreAuthorize(KeycloakRoles.ADMIN)
    public BatchResultDto lot(@RequestParam(defaultValue = "JENA-01") String capteurCode,
                              @RequestParam(defaultValue = "GRU") ModeleIA modele,
                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime debut,
                              @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fin,
                              @RequestParam(defaultValue = "true") boolean reevaluer) {
        return service.lot(capteurCode, modele, debut, fin, reevaluer);
    }

    @GetMapping("/{id}")
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public PrevisionDto get(@PathVariable Long id) {
        return service.get(id);
    }

    @Operation(summary = "Dernières prévisions (sans le détail des valeurs)")
    @GetMapping
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public List<PrevisionDto> lister(@RequestParam(defaultValue = "JENA-01") String capteurCode,
                                     @RequestParam(required = false) ModeleIA modele,
                                     @RequestParam(defaultValue = "50") int limite) {
        return service.lister(capteurCode, modele, limite);
    }

    @Operation(summary = "Valeurs prévues dont l'instant cible est dans [debut, fin] (utilisé par le service d'alerte)")
    @GetMapping("/values")
    @PreAuthorize(KeycloakRoles.OPERATEUR_OU_SERVICE)
    public List<PredictionValueDto> valeurs(@RequestParam(defaultValue = "JENA-01") String capteurCode,
                                            @RequestParam(defaultValue = "GRU") ModeleIA modele,
                                            @RequestParam(defaultValue = "1") int horizon,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime debut,
                                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fin) {
        return service.valeurs(capteurCode, modele, horizon, debut, fin);
    }
}

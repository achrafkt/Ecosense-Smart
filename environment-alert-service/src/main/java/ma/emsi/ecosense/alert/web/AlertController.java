package ma.emsi.ecosense.alert.web;

import ma.emsi.ecosense.alert.security.KeycloakRoles;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import ma.emsi.ecosense.alert.domain.StatutAlerte;
import ma.emsi.ecosense.alert.domain.TypeRegle;
import ma.emsi.ecosense.alert.domain.Variable;
import ma.emsi.ecosense.alert.dto.AlerteDto;
import ma.emsi.ecosense.alert.dto.EvaluationResultDto;
import ma.emsi.ecosense.alert.dto.ObservationDto;
import ma.emsi.ecosense.alert.dto.StatsDto;
import ma.emsi.ecosense.alert.service.AlertService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/alerts")
public class AlertController {

    private final AlertService service;

    public AlertController(AlertService service) {
        this.service = service;
    }

    @Operation(summary = "Évalue une liste de mesures (usage manuel interne ; flux normal : événement observation.validated)")
    @PostMapping("/evaluate")
    @PreAuthorize(KeycloakRoles.SERVICE)
    public EvaluationResultDto evaluer(@RequestBody List<ObservationDto> mesures) {
        return service.evaluer(mesures);
    }

    @Operation(summary = "Réévalue un intervalle (usage manuel interne ; flux normal : événement prediction.batch.completed)")
    @PostMapping("/reevaluate")
    @PreAuthorize(KeycloakRoles.SERVICE)
    public EvaluationResultDto reevaluer(
            @RequestParam(defaultValue = "JENA-01") String capteurCode,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime debut,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fin) {
        return service.reevaluer(capteurCode, debut, fin);
    }

    @Operation(summary = "Liste filtrée des alertes, les plus récentes d'abord")
    @GetMapping
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public List<AlerteDto> lister(
            @RequestParam(required = false) StatutAlerte statut,
            @RequestParam(required = false) String capteurCode,
            @RequestParam(required = false) Variable variable,
            @RequestParam(required = false) TypeRegle type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime debut,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime fin,
            @RequestParam(defaultValue = "200") int limite) {
        return service.rechercher(statut, capteurCode, variable, type, debut, fin, limite);
    }

    @GetMapping("/{id}")
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public AlerteDto get(@PathVariable Long id) {
        return service.get(id);
    }

    @Operation(summary = "Acquitte une alerte")
    @PutMapping("/{id}/ack")
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public AlerteDto acquitter(@PathVariable Long id) {
        return service.acquitter(id);
    }

    @Operation(summary = "Comptages par statut, type, sévérité et variable (tableau de bord)")
    @GetMapping("/stats")
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public StatsDto stats() {
        return service.stats();
    }
}

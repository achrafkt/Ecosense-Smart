package ma.emsi.ecosense.alert.web;

import ma.emsi.ecosense.alert.security.KeycloakRoles;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import ma.emsi.ecosense.alert.dto.RegleDto;
import ma.emsi.ecosense.alert.dto.RegleUpdateDto;
import ma.emsi.ecosense.alert.service.RuleService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/rules")
public class RuleController {

    private final RuleService service;

    public RuleController(RuleService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(KeycloakRoles.OPERATEUR)
    public List<RegleDto> lister() {
        return service.lister();
    }

    @Operation(summary = "Modifie les seuils, la durée ou l'activation d'une règle")
    @PutMapping("/{id}")
    @PreAuthorize(KeycloakRoles.ADMIN)
    public RegleDto modifier(@PathVariable Long id, @RequestBody RegleUpdateDto update) {
        return service.modifier(id, update);
    }

    @Operation(summary = "Recharge toutes les règles depuis alert_thresholds.json")
    @PostMapping("/reload")
    @PreAuthorize(KeycloakRoles.ADMIN)
    public List<RegleDto> recharger() {
        return service.recharger();
    }
}

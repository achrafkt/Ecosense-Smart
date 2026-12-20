package ma.emsi.ecosense.observation.web;

import ma.emsi.ecosense.observation.security.KeycloakRoles;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import ma.emsi.ecosense.observation.dto.ImportReportDto;
import ma.emsi.ecosense.observation.service.ImportResult;
import ma.emsi.ecosense.observation.service.ImportService;
import ma.emsi.ecosense.observation.service.ObservationQueryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

@RestController
@RequestMapping("/api/data")
public class DataImportController {

    private final ImportService importService;
    private final ObservationQueryService queries;

    public DataImportController(ImportService importService, ObservationQueryService queries) {
        this.importService = importService;
        this.queries = queries;
    }

    @Operation(summary = "Importe un CSV de mesures horaires (horodatage = fin de l'heure) ; les mesures valides "
            + "sont publiées (observation.validated, RabbitMQ) après commit")
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(KeycloakRoles.ADMIN)
    public ResponseEntity<ImportReportDto> importer(@RequestParam("file") MultipartFile file,
                                                    @RequestParam(defaultValue = "JENA-01") String capteurCode)
            throws IOException {
        if (file.isEmpty()) throw new IllegalArgumentException("Fichier vide");
        ImportResult result = importService.importCsv(file.getInputStream(), file.getOriginalFilename(), capteurCode);
        return ResponseEntity.status(HttpStatus.CREATED).body(result.rapport());
    }

    @Operation(summary = "Historique des imports")
    @GetMapping("/imports")
    @PreAuthorize(KeycloakRoles.ADMIN)
    public List<ImportReportDto> imports() {
        return queries.imports();
    }
}

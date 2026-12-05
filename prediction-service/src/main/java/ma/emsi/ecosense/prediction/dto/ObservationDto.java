package ma.emsi.ecosense.prediction.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;

/** Mesure horaire d'observation-service, transmise telle quelle à ai-inference. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ObservationDto(Long id, String capteurCode, LocalDateTime horodatage, Double pression, Double temperature,
                             Double humidite, Double vpMax, Double vpDef, Double humiditeSpecifique, Double densiteAir,
                             Double vitesseVent, Double ventX, Double ventY, boolean valide) {
}

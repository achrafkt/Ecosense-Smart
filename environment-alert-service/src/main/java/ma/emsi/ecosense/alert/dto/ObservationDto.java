package ma.emsi.ecosense.alert.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDateTime;

/** Mesure horaire telle qu'exposée par observation-service (horodatage = fin de l'heure). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ObservationDto(
        Long id,
        String capteurCode,
        LocalDateTime horodatage,
        Double pression,
        Double temperature,
        Double humidite,
        Double vitesseVent,
        boolean valide) {
}

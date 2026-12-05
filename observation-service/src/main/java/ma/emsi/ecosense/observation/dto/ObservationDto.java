package ma.emsi.ecosense.observation.dto;

import ma.emsi.ecosense.observation.domain.Observation;

import java.time.LocalDateTime;

/** Représentation REST d'une mesure horaire (horodatage = fin de l'heure). */
public record ObservationDto(
        Long id,
        String capteurCode,
        LocalDateTime horodatage,
        Double pression,
        Double temperature,
        Double humidite,
        Double vpMax,
        Double vpDef,
        Double humiditeSpecifique,
        Double densiteAir,
        Double vitesseVent,
        Double ventX,
        Double ventY,
        boolean valide) {

    public static ObservationDto from(Observation o) {
        return new ObservationDto(o.getId(), o.getCapteur().getCode(), o.getHorodatage(),
                o.getPression(), o.getTemperature(), o.getHumidite(), o.getVpMax(), o.getVpDef(),
                o.getHumiditeSpecifique(), o.getDensiteAir(), o.getVitesseVent(), o.getVentX(), o.getVentY(),
                o.isValide());
    }
}

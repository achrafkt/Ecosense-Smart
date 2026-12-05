package ma.emsi.ecosense.observation.dto;

import ma.emsi.ecosense.observation.domain.Capteur;

public record CapteurDto(Long id, String code, String nom, String localisation) {
    public static CapteurDto from(Capteur c) {
        return new CapteurDto(c.getId(), c.getCode(), c.getNom(), c.getLocalisation());
    }
}

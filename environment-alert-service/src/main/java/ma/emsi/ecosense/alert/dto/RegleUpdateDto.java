package ma.emsi.ecosense.alert.dto;

/** Champs modifiables d'une règle ; un champ null est laissé inchangé. */
public record RegleUpdateDto(Double seuilMin, Double seuilMax, Integer dureeH, Boolean active) {
}

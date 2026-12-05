package ma.emsi.ecosense.prediction.dto;

import ma.emsi.ecosense.prediction.domain.Variable;

import java.time.LocalDateTime;

/** Valeur prévue pour un instant cible (contrat utilisé par environment-alert-service). */
public record PredictionValueDto(Long previsionId, LocalDateTime cible, Variable variable, Integer horizon,
                                 Double valeur) {
}

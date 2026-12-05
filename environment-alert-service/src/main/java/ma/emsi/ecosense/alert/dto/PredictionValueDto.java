package ma.emsi.ecosense.alert.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import ma.emsi.ecosense.alert.domain.Variable;

import java.time.LocalDateTime;

/**
 * Valeur prévue pour un instant cible, renvoyée par
 * prediction-service : GET /api/predictions/values?capteurCode=..&debut=..&fin=..&horizon=1
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PredictionValueDto(Long previsionId, LocalDateTime cible, Variable variable, Integer horizon,
                                 Double valeur) {
}

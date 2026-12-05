package ma.emsi.ecosense.prediction.dto;

import ma.emsi.ecosense.prediction.domain.ModeleIA;

import java.time.LocalDateTime;

/**
 * Demande de prévision. capteurCode : JENA-01 par défaut ; modele : GRU par défaut ;
 * fin : heure d'émission souhaitée (dernière mesure de la fenêtre), par défaut la dernière mesure disponible.
 */
public record PredictionRequestDto(String capteurCode, ModeleIA modele, LocalDateTime fin) {
}

package ma.emsi.ecosense.prediction.dto;

import ma.emsi.ecosense.prediction.domain.ModeleIA;

import java.time.LocalDateTime;
import java.util.Map;

public record BatchResultDto(String capteurCode, ModeleIA modele, LocalDateTime debut, LocalDateTime fin,
                             int fenetres, int previsions, int ignorees, Double latenceModeleMs,
                             Double latenceTotaleMs, Map<String, Object> reevaluationAlertes) {
}

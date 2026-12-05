package ma.emsi.ecosense.alert.dto;

import java.util.Map;

public record StatsDto(long total, Map<String, Long> parStatut, Map<String, Long> parType,
                       Map<String, Long> parSeverite, Map<String, Long> parVariable) {
}

package ma.emsi.ecosense.prediction.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Contrats JSON d'ai-inference (FastAPI). */
public final class AiDtos {

    private AiDtos() {
    }

    public record PredictRequest(String model, List<ObservationDto> observations) {
    }

    public record BatchRequest(String model, List<ObservationDto> observations, LocalDateTime debut, LocalDateTime fin) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Prediction(String variable,
                             @JsonProperty("variable_code") String variableCode,
                             @JsonProperty("horizon_h") int horizonH,
                             @JsonProperty("target_time") LocalDateTime targetTime,
                             double value) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PredictResponse(String model,
                                  @JsonProperty("issued_at") LocalDateTime issuedAt,
                                  List<Prediction> predictions,
                                  @JsonProperty("latency_ms") Map<String, Double> latencyMs) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Forecast(@JsonProperty("issued_at") LocalDateTime issuedAt, List<Prediction> predictions) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BatchResponse(String model, int windows,
                                @JsonProperty("forecasts_count") int forecastsCount,
                                int skipped,
                                @JsonProperty("latency_ms") Map<String, Double> latencyMs,
                                List<Forecast> forecasts) {
    }
}

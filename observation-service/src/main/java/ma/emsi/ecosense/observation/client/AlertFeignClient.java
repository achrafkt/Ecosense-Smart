package ma.emsi.ecosense.observation.client;

import ma.emsi.ecosense.observation.dto.ObservationDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

/**
 * environment-alert-service POST /api/alerts/evaluate (appel interne, non exposé par la passerelle),
 * résolu par Eureka. Délais : contextId alertEvaluate (config-repo/observation-service.yml).
 */
@FeignClient(name = "environment-alert-service", contextId = "alertEvaluate")
public interface AlertFeignClient {

    @PostMapping("/api/alerts/evaluate")
    void evaluer(@RequestBody List<ObservationDto> mesures);
}

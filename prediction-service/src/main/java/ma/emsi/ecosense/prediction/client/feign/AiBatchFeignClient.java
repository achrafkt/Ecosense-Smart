package ma.emsi.ecosense.prediction.client.feign;

import ma.emsi.ecosense.prediction.dto.AiDtos;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** ai-inference POST /predict/batch (une prévision par heure d'émission). Délai de lecture : 120 s (contextId aiBatch). */
@FeignClient(name = "ai-inference", contextId = "aiBatch")
public interface AiBatchFeignClient {

    @PostMapping("/predict/batch")
    AiDtos.BatchResponse batch(@RequestBody AiDtos.BatchRequest request);
}

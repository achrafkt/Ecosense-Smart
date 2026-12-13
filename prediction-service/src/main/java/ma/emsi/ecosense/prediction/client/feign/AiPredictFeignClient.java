package ma.emsi.ecosense.prediction.client.feign;

import ma.emsi.ecosense.prediction.dto.AiDtos;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/** ai-inference POST /predict (une fenêtre de 72 h). Délai de lecture : 10 s (contextId aiPredict). */
@FeignClient(name = "ai-inference", contextId = "aiPredict")
public interface AiPredictFeignClient {

    @PostMapping("/predict")
    AiDtos.PredictResponse predict(@RequestBody AiDtos.PredictRequest request);
}

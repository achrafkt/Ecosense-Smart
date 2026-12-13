package ma.emsi.ecosense.alert.client.feign;

import ma.emsi.ecosense.alert.dto.PredictionValueDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** prediction-service, résolu par Eureka (délais : contextId predictionValues). */
@FeignClient(name = "prediction-service", contextId = "predictionValues")
public interface PredictionFeignClient {

    @GetMapping("/api/predictions/values")
    List<PredictionValueDto> valeurs(@RequestParam("capteurCode") String capteurCode,
                                     @RequestParam("debut") String debut,
                                     @RequestParam("fin") String fin,
                                     @RequestParam("horizon") int horizon);
}

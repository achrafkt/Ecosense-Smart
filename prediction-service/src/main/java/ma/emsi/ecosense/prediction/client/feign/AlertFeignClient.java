package ma.emsi.ecosense.prediction.client.feign;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Map;

/** environment-alert-service POST /api/alerts/reevaluate (appel interne, non exposé par la passerelle). */
@FeignClient(name = "environment-alert-service", contextId = "alertReevaluate")
public interface AlertFeignClient {

    @PostMapping("/api/alerts/reevaluate")
    Map<String, Object> reevaluer(@RequestParam("capteurCode") String capteurCode,
                                  @RequestParam("debut") String debut,
                                  @RequestParam("fin") String fin);
}

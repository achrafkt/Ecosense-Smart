package ma.emsi.ecosense.alert.client.feign;

import ma.emsi.ecosense.alert.dto.ObservationDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/** observation-service, résolu par Eureka (délais : contextId observationSeries). */
@FeignClient(name = "observation-service", contextId = "observationSeries")
public interface ObservationFeignClient {

    @GetMapping("/api/observations")
    List<ObservationDto> intervalle(@RequestParam("capteurCode") String capteurCode,
                                    @RequestParam("debut") String debut,
                                    @RequestParam("fin") String fin);
}

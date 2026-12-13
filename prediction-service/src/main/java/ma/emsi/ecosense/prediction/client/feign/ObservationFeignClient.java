package ma.emsi.ecosense.prediction.client.feign;

import ma.emsi.ecosense.prediction.dto.ObservationDto;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * observation-service, résolu par Eureka. Délais : spring.cloud.openfeign.client.config.observationSeries
 * (config-repo/prediction-service.yml). Dates au format ISO-8601 local (aaaa-MM-jjTHH:mm:ss).
 */
@FeignClient(name = "observation-service", contextId = "observationSeries")
public interface ObservationFeignClient {

    /** Les `heures` dernières mesures se terminant à `fin` (paramètre omis si null : dernière mesure). */
    @GetMapping("/api/observations")
    List<ObservationDto> fenetre(@RequestParam("capteurCode") String capteurCode,
                                 @RequestParam("heures") int heures,
                                 @RequestParam(value = "fin", required = false) String fin);

    @GetMapping("/api/observations")
    List<ObservationDto> intervalle(@RequestParam("capteurCode") String capteurCode,
                                    @RequestParam("debut") String debut,
                                    @RequestParam("fin") String fin);
}

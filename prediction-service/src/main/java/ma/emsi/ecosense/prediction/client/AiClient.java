package ma.emsi.ecosense.prediction.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import ma.emsi.ecosense.prediction.client.feign.AiBatchFeignClient;
import ma.emsi.ecosense.prediction.client.feign.AiPredictFeignClient;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.service.InputRejectedException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.springframework.stereotype.Component;

import java.util.function.Supplier;

/** Appels à ai-inference (FastAPI, OpenFeign). Un 422 du modèle devient un 422 ; toute autre erreur, un 503. */
@Component
public class AiClient {

    private final AiPredictFeignClient predict;
    private final AiBatchFeignClient batch;
    private final ObjectMapper mapper;

    public AiClient(AiPredictFeignClient predict, AiBatchFeignClient batch, ObjectMapper mapper) {
        this.predict = predict;
        this.batch = batch;
        this.mapper = mapper;
    }

    public AiDtos.PredictResponse predict(AiDtos.PredictRequest req) {
        return call(() -> predict.predict(req));
    }

    public AiDtos.BatchResponse batch(AiDtos.BatchRequest req) {
        return call(() -> batch.batch(req));
    }

    private <T> T call(Supplier<T> s) {
        try {
            return s.get();
        } catch (FeignException e) {
            if (e.status() >= 400 && e.status() < 500) throw rejet(e);
            throw new UpstreamException("ai-inference injoignable : " + e.getMessage());
        }
    }

    private RuntimeException rejet(FeignException e) {
        String detail = e.contentUTF8();
        try {
            JsonNode n = mapper.readTree(detail);
            if (n.has("detail")) detail = n.get("detail").toString().replace("\"", "");
        } catch (Exception ignored) {
            // corps non JSON : message brut
        }
        return e.status() == 422 ? new InputRejectedException("ai-inference : " + detail)
                : new UpstreamException("ai-inference : " + e.status() + " " + detail);
    }
}

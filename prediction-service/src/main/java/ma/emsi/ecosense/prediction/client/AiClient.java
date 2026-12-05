package ma.emsi.ecosense.prediction.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ma.emsi.ecosense.prediction.dto.AiDtos;
import ma.emsi.ecosense.prediction.service.InputRejectedException;
import ma.emsi.ecosense.prediction.service.UpstreamException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Appels à ai-inference (FastAPI). Un 422 du modèle devient un 422 ; toute autre erreur, un 503. */
@Component
public class AiClient {

    private final RestClient client;
    private final ObjectMapper mapper;

    public AiClient(RestClient aiRestClient, ObjectMapper mapper) {
        this.client = aiRestClient;
        this.mapper = mapper;
    }

    public AiDtos.PredictResponse predict(AiDtos.PredictRequest req) {
        try {
            return client.post().uri("/predict").body(req).retrieve().body(AiDtos.PredictResponse.class);
        } catch (HttpClientErrorException e) {
            throw rejet(e);
        } catch (RestClientException e) {
            throw new UpstreamException("ai-inference injoignable : " + e.getMessage());
        }
    }

    public AiDtos.BatchResponse batch(AiDtos.BatchRequest req) {
        try {
            return client.post().uri("/predict/batch").body(req).retrieve().body(AiDtos.BatchResponse.class);
        } catch (HttpClientErrorException e) {
            throw rejet(e);
        } catch (RestClientException e) {
            throw new UpstreamException("ai-inference injoignable : " + e.getMessage());
        }
    }

    private RuntimeException rejet(HttpClientErrorException e) {
        String detail = e.getResponseBodyAsString();
        try {
            JsonNode n = mapper.readTree(detail);
            if (n.has("detail")) detail = n.get("detail").toString().replace("\"", "");
        } catch (Exception ignored) {
            // corps non JSON : message brut
        }
        return e.getStatusCode().value() == 422 ? new InputRejectedException("ai-inference : " + detail)
                : new UpstreamException("ai-inference : " + e.getStatusCode() + " " + detail);
    }
}

package com.tomato.aisupport.application;

import com.tomato.aisupport.config.ServiceTokenProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@Component
public class BackendDataClient {

    private final ServiceTokenProvider serviceTokenProvider;
    private final RestClient restClient;

    public BackendDataClient(ServiceTokenProvider serviceTokenProvider) {
        this.serviceTokenProvider = serviceTokenProvider;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> fetchOrderContext(String orderId, String userAuthHeader) {
        try {
            String token = serviceTokenProvider.issueServiceToken("order:read");
            return restClient.get()
                    .uri("http://order:8080/internal/orders/{id}/context", orderId)
                    .header("Authorization", "Bearer " + token)
                    .header("X-User-Authorization", userAuthHeader)
                    .retrieve()
                    .body(Map.class);
        } catch (HttpClientErrorException e) {
            throw new ResponseStatusException(e.getStatusCode(), e.getStatusText());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Order service unavailable");
        }
    }

    /** The customer's most relevant order, or null when there is none or it cannot be looked up. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> fetchLatestOrderContext(String userAuthHeader) {
        try {
            return restClient.get()
                    .uri("http://order:8080/internal/orders/latest/context")
                    .header("Authorization", "Bearer " + serviceTokenProvider.issueServiceToken("order:read"))
                    .header("X-User-Authorization", userAuthHeader)
                    .retrieve()
                    .body(Map.class);
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> fetchTracking(String orderId, String userAuthHeader) {
        try {
            String token = serviceTokenProvider.issueServiceToken("tracking:read");
            return restClient.get()
                    .uri("http://tracking:8080/internal/orders/{id}/tracking", orderId)
                    .header("Authorization", "Bearer " + token)
                    .header("X-User-Authorization", userAuthHeader)
                    .retrieve()
                    .body(Map.class);
        } catch (HttpClientErrorException e) {
            throw new ResponseStatusException(e.getStatusCode(), e.getStatusText());
        } catch (Exception e) {
            return null; // Tracking outage degrades gracefully to unavailable
        }
    }
}

package com.tomato.auth.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** Creates restaurants in Order and riders in Dispatch. Repeating a call with the same values is harmless. */
@Component
public class PartnerClient {

    private final RestClient restClient;
    private final String orderBaseUrl;
    private final String dispatchBaseUrl;

    public PartnerClient(
            @Value("${ORDER_BASE_URL:http://order:8080}") String orderBaseUrl,
            @Value("${DISPATCH_BASE_URL:http://dispatch:8080}") String dispatchBaseUrl) {
        this.orderBaseUrl = orderBaseUrl;
        this.dispatchBaseUrl = dispatchBaseUrl;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /** With {@code menuRequired}, customers can only order dishes from the menu, at its prices. */
    public void createRestaurant(String serviceToken, String id, String name, double lat, double lng, boolean menuRequired) {
        post(orderBaseUrl + "/internal/restaurants", serviceToken,
                Map.of("id", id, "owner_identity_id", id, "name", name, "pickup_lat", lat, "pickup_lng", lng,
                        "menu_required", menuRequired),
                "Order provisioning unavailable");
    }

    public void createOnlineRider(String serviceToken, String id, int capacity, double lat, double lng) {
        createRider(serviceToken, Map.of("id", id, "capacity", capacity, "lat", lat, "lng", lng));
    }

    /** The rider appears on the map only after sending a first location. */
    public void createOfflineRider(String serviceToken, String id, int capacity) {
        createRider(serviceToken, Map.of("id", id, "capacity", capacity));
    }

    private void createRider(String serviceToken, Map<String, Object> rider) {
        post(dispatchBaseUrl + "/internal/riders", serviceToken, rider, "Dispatch provisioning unavailable");
    }

    private void post(String url, String serviceToken, Map<String, Object> body, String failure) {
        try {
            restClient.post().uri(url)
                    .header("Authorization", "Bearer " + serviceToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, failure);
        }
    }
}

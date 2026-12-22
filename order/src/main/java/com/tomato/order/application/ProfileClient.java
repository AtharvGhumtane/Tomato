package com.tomato.order.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

/** Reads the caller's profile from Auth with the caller's own token, so nobody can write under another name. */
@Component
public class ProfileClient {

    private record Profile(String name) {}

    private final RestClient restClient;

    public ProfileClient(@Value("${AUTH_BASE_URL:http://auth:8080}") String authBaseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(500);
        factory.setReadTimeout(2000);
        this.restClient = RestClient.builder().baseUrl(authBaseUrl).requestFactory(factory).build();
    }

    public String nameOf(String authorization) {
        try {
            return restClient.get().uri("/api/auth/me").header("Authorization", authorization)
                    .retrieve().body(Profile.class).name();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Your profile could not be read. Try again in a moment.");
        }
    }
}

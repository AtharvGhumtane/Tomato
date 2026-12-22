package com.tomato.auth.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

/** Talks to Google using the OAuth 2.0 authorization code flow with PKCE. */
@Component
public class GoogleClient {

    private static final Set<String> ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");

    public record GoogleUser(String subject, String email, String name) {}

    private final String clientId;
    private final String clientSecret;
    private final String authUrl;
    private final String tokenUrl;
    private final String redirectUri;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public GoogleClient(
            @Value("${GOOGLE_CLIENT_ID:}") String clientId,
            @Value("${GOOGLE_CLIENT_SECRET:}") String clientSecret,
            @Value("${GOOGLE_AUTH_URL:https://accounts.google.com/o/oauth2/v2/auth}") String authUrl,
            @Value("${GOOGLE_TOKEN_URL:https://oauth2.googleapis.com/token}") String tokenUrl,
            @Value("${WEB_BASE_URL:http://localhost:3000}") String webBaseUrl,
            ObjectMapper objectMapper) {
        this.clientId = clientId.strip();
        this.clientSecret = clientSecret.strip();
        this.authUrl = authUrl;
        this.tokenUrl = tokenUrl;
        this.redirectUri = webBaseUrl + "/api/auth/google/callback";
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        factory.setReadTimeout(5000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public boolean isConfigured() {
        return !clientId.isEmpty() && !clientSecret.isEmpty();
    }

    public URI loginPage(String state, String nonce, String verifier) {
        return UriComponentsBuilder.fromUriString(authUrl)
                .queryParam("client_id", "{client}")
                .queryParam("redirect_uri", "{redirect}")
                .queryParam("response_type", "code")
                .queryParam("scope", "{scope}")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge", challenge(verifier))
                .queryParam("code_challenge_method", "S256")
                .queryParam("prompt", "select_account")
                .encode()
                .buildAndExpand(Map.of("client", clientId, "redirect", redirectUri, "scope", "openid email profile"))
                .toUri();
    }

    /** Exchanges the code for the person's verified Google identity. */
    public GoogleUser fetchUser(String code, String nonce, String verifier) {
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        form.add("redirect_uri", redirectUri);
        form.add("code_verifier", verifier);
        String response = restClient.post().uri(tokenUrl)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);
        return readIdToken(objectMapper.readTree(response).path("id_token").asString(), nonce);
    }

    /**
     * The token comes straight from Google over HTTPS and never passes through the browser, so OpenID Connect
     * allows trusting the connection instead of checking the signature. The claims must still be checked.
     */
    private GoogleUser readIdToken(String idToken, String nonce) {
        String payload = new String(Base64.getUrlDecoder().decode(idToken.split("\\.")[1]), StandardCharsets.UTF_8);
        JsonNode claims = objectMapper.readTree(payload);
        boolean valid = ISSUERS.contains(claims.path("iss").asString())
                && clientId.equals(claims.path("aud").asString())
                && nonce.equals(claims.path("nonce").asString())
                && claims.path("exp").asLong() > Instant.now().getEpochSecond()
                && claims.path("email_verified").asBoolean()
                && !claims.path("sub").asString().isBlank()
                && !claims.path("email").asString().isBlank();
        if (!valid) {
            throw new IllegalStateException("Google returned an identity that failed validation");
        }
        String email = claims.path("email").asString();
        return new GoogleUser(claims.path("sub").asString(), email, claims.path("name").asString(email));
    }

    private static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

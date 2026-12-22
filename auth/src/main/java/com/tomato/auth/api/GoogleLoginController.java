package com.tomato.auth.api;

import com.tomato.auth.application.AccountService.RoleRequest;
import com.tomato.auth.application.GoogleClient;
import com.tomato.auth.application.GoogleLoginService;
import com.tomato.auth.application.GoogleLoginService.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * Google login: /start sends the browser to Google, /callback receives it back, and the app then calls /finish.
 * Codes travel only in HttpOnly cookies, so they never appear in the app's address bar or scripts.
 */
@RestController
@RequestMapping("/api/auth/google")
public class GoogleLoginController {

    private static final Logger log = LoggerFactory.getLogger(GoogleLoginController.class);
    private static final String FLOW_COOKIE = "tomato_google_flow";
    private static final String LOGIN_COOKIE = "tomato_google_login";
    private static final Duration COOKIE_AGE = Duration.ofMinutes(GoogleLoginService.VALID_MINUTES);

    private final GoogleClient google;
    private final GoogleLoginService logins;
    private final String webBaseUrl;

    public GoogleLoginController(GoogleClient google, GoogleLoginService logins,
                                 @Value("${WEB_BASE_URL:http://localhost:3000}") String webBaseUrl) {
        this.google = google;
        this.logins = logins;
        this.webBaseUrl = webBaseUrl;
    }

    /** The password links an existing account; the role creates a new one. */
    public record FinishRequest(@Size(max = 200) String password, @Size(max = 80) String name, @Valid RoleRequest role) {}

    @GetMapping
    public Map<String, Boolean> status() {
        return Map.of("enabled", google.isConfigured());
    }

    @GetMapping("/start")
    public ResponseEntity<Void> start() {
        requireConfigured();
        String state = GoogleLoginService.randomToken();
        String nonce = GoogleLoginService.randomToken();
        String verifier = GoogleLoginService.randomToken();
        // Lax, because the browser must send this cookie when it comes back from Google's site
        return redirect(google.loginPage(state, nonce, verifier),
                cookie(FLOW_COOKIE, String.join(".", state, nonce, verifier), "Lax", COOKIE_AGE));
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code,
                                         @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error,
                                         @CookieValue(name = FLOW_COOKIE, required = false) String flow) {
        requireConfigured();
        ResponseCookie clearFlow = cookie(FLOW_COOKIE, "", "Lax", Duration.ZERO);
        String[] expected = flow == null ? new String[0] : flow.split("\\.");
        // The state proves that this browser started the login, not another site
        if (expected.length != 3 || !expected[0].equals(state)) {
            return redirect(page("/login?google=failed"), clearFlow);
        }
        if (error != null || code == null) {
            return redirect(page("/login?google=cancelled"), clearFlow);
        }
        try {
            String loginCode = logins.remember(google.fetchUser(code, expected[1], expected[2]));
            return redirect(page("/login/google"), clearFlow, cookie(LOGIN_COOKIE, loginCode, "Strict", COOKIE_AGE));
        } catch (Exception e) {
            log.warn("Google login failed: {}", e.getMessage());
            return redirect(page("/login?google=failed"), clearFlow);
        }
    }

    @PostMapping("/finish")
    public ResponseEntity<Result> finish(@CookieValue(name = LOGIN_COOKIE, required = false) String code,
                                         @Valid @RequestBody FinishRequest req) {
        Result result = logins.finish(code, req.password(), req.name(), req.role());
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (result.session() != null) {
            response.header(HttpHeaders.SET_COOKIE, cookie(LOGIN_COOKIE, "", "Strict", Duration.ZERO).toString());
        }
        return response.body(result);
    }

    private void requireConfigured() {
        if (!google.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Google login is not set up");
        }
    }

    private URI page(String path) {
        return URI.create(webBaseUrl + path);
    }

    private static ResponseEntity<Void> redirect(URI location, ResponseCookie... cookies) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.FOUND).location(location);
        for (ResponseCookie cookie : cookies) {
            response.header(HttpHeaders.SET_COOKIE, cookie.toString());
        }
        return response.build();
    }

    private ResponseCookie cookie(String name, String value, String sameSite, Duration age) {
        return ResponseCookie.from(name, value).path("/api/auth/google").httpOnly(true)
                .secure(webBaseUrl.startsWith("https://")).sameSite(sameSite).maxAge(age).build();
    }
}

package com.tomato.auth.api;

import com.tomato.auth.application.TokenService;
import com.tomato.auth.domain.Identity;
import com.tomato.auth.persistence.IdentityRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class LoginController {

    private final IdentityRepository identityRepository;
    private final TokenService tokenService;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public LoginController(IdentityRepository identityRepository, TokenService tokenService) {
        this.identityRepository = identityRepository;
        this.tokenService = tokenService;
    }

    public record LoginRequest(@NotBlank String login, @NotBlank String password) {}

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody LoginRequest req) {
        Identity identity = identityRepository.findByLogin(req.login())
                .filter(Identity::isEnabled)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials"));

        if (identity.getPasswordHash() == null || !passwordEncoder.matches(req.password(), identity.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid credentials");
        }

        String token = tokenService.issueUserToken(identity.getId(), identity.getRole());
        return Map.of("token", token, "expires_in", 3600);
    }
}

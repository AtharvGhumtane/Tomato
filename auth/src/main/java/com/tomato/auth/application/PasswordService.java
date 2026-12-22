package com.tomato.auth.application;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

@Component
public class PasswordService {

    private static final int BCRYPT_MAX_BYTES = 72;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String unusedHash = encoder.encode("no account has this hash");

    public String hash(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This password is too long");
        }
        return encoder.encode(password);
    }

    /** Takes as long without a stored hash, so response times do not reveal which logins exist. */
    public boolean matches(String password, String storedHash) {
        boolean matches = encoder.matches(password, storedHash != null ? storedHash : unusedHash);
        return matches && storedHash != null;
    }
}

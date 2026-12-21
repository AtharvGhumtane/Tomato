package com.tomato.payment.application;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

@Component
public class SignatureVerifier {

    private static final long MAX_SKEW_SECONDS = 300L;

    private final byte[] secretBytes;

    public SignatureVerifier(@Value("${PAYMENT_WEBHOOK_SECRET:}") String secret) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must be configured");
        }
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
    }

    public boolean verify(String signatureHeader, byte[] rawBody) {
        return verify(signatureHeader, rawBody, Instant.now().getEpochSecond());
    }

    public boolean verify(String signatureHeader, byte[] rawBody, long nowEpochSeconds) {
        if (signatureHeader == null || signatureHeader.isBlank() || rawBody == null) {
            return false;
        }

        String timestampStr = null;
        List<String> signatures = new ArrayList<>();
        for (String part : signatureHeader.split(",")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("t=")) {
                if (timestampStr != null) {
                    return false; // Require exactly one timestamp
                }
                timestampStr = trimmed.substring(2).trim();
            } else if (trimmed.startsWith("v1=")) {
                signatures.add(trimmed.substring(3).trim());
            }
        }

        if (timestampStr == null || signatures.isEmpty()) {
            return false;
        }

        long timestamp;
        try {
            timestamp = Long.parseLong(timestampStr);
        } catch (NumberFormatException e) {
            return false;
        }

        if (Math.abs(nowEpochSeconds - timestamp) > MAX_SKEW_SECONDS) {
            return false;
        }

        byte[] expected = computeHmac(timestampStr, rawBody);
        HexFormat hex = HexFormat.of();
        for (String sig : signatures) {
            byte[] provided;
            try {
                provided = hex.parseHex(sig);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (provided.length == expected.length && MessageDigest.isEqual(expected, provided)) {
                return true;
            }
        }
        return false;
    }

    public byte[] computeHmac(String timestampStr, byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
            mac.update(timestampStr.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) '.');
            mac.update(rawBody);
            return mac.doFinal();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", e);
        }
    }
}

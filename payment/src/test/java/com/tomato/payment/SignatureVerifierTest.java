package com.tomato.payment;

import com.tomato.payment.application.SignatureVerifier;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class SignatureVerifierTest {

    private static final String SECRET = "test_webhook_secret_123";
    private final SignatureVerifier verifier = new SignatureVerifier(SECRET);

    @Test
    void validSignatureWithinWindowPasses() {
        long now = 1_700_000_000L;
        byte[] body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"o1\",\"amount\":500}}".getBytes(StandardCharsets.UTF_8);
        String sig = HexFormat.of().formatHex(verifier.computeHmac(String.valueOf(now), body));
        assertTrue(verifier.verify("t=" + now + ",v1=" + sig, body, now + 120));
    }

    @Test
    void expiredTimestampIsRejected() {
        long now = 1_700_000_000L;
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        String sig = HexFormat.of().formatHex(verifier.computeHmac(String.valueOf(now), body));
        assertFalse(verifier.verify("t=" + now + ",v1=" + sig, body, now + 301));
    }

    @Test
    void alteredBodyIsRejected() {
        long now = 1_700_000_000L;
        byte[] body = "{\"amount\":500}".getBytes(StandardCharsets.UTF_8);
        byte[] tampered = "{\"amount\":501}".getBytes(StandardCharsets.UTF_8);
        String sig = HexFormat.of().formatHex(verifier.computeHmac(String.valueOf(now), body));
        assertFalse(verifier.verify("t=" + now + ",v1=" + sig, tampered, now));
    }

    @Test
    void missingOrDuplicateTimestampRejected() {
        long now = 1_700_000_000L;
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        assertFalse(verifier.verify(null, body, now));
        assertFalse(verifier.verify("t=" + now + ",t=" + now + ",v1=deadbeef", body, now));
    }
}

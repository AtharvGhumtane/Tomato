package com.tomato.payment.api;

import com.tomato.payment.application.WebhookService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/payments/webhook")
public class WebhookController {

    private final WebhookService webhookService;

    public WebhookController(WebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping
    public Map<String, Object> handleWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signatureHeader,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @RequestBody byte[] rawBody) {
        return webhookService.processWebhook(signatureHeader, rawBody, requestId);
    }
}

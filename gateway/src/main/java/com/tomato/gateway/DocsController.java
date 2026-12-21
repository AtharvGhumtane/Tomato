package com.tomato.gateway;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class DocsController {

    @GetMapping(value = "/docs", produces = MediaType.TEXT_HTML_VALUE)
    public Mono<String> swaggerUi() {
        return Mono.just("""
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8">
                  <title>Tomato Live API Docs</title>
                  <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5/swagger-ui.css" />
                </head>
                <body>
                  <div id="swagger-ui"></div>
                  <script src="https://unpkg.com/swagger-ui-dist@5/swagger-ui-bundle.js"></script>
                  <script>
                    window.onload = () => {
                      SwaggerUIBundle({ url: '/v3/api-docs', dom_id: '#swagger-ui' });
                    };
                  </script>
                </body>
                </html>
                """);
    }

    @GetMapping(value = "/v3/api-docs", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> openApiSpec() {
        Map<String, Object> paths = new LinkedHashMap<>();
        paths.put("/api/auth/login", Map.of("post", Map.of("summary", "Login and issue RS256 JWT")));
        paths.put("/api/eval/actors", Map.of("post", Map.of("summary", "Provision evaluation actors (when EVAL_ENABLED=true)")));
        paths.put("/api/orders", Map.of("post", Map.of("summary", "Create order (Idempotency-Key required)")));
        paths.put("/api/orders/{id}", Map.of("get", Map.of("summary", "Get authorized order details")));
        paths.put("/api/orders/{id}/status", Map.of("post", Map.of("summary", "Transition order status")));
        paths.put("/api/orders/{id}/track", Map.of("get", Map.of("summary", "Live SSE order tracking and ETA")));
        paths.put("/api/riders/{id}/location", Map.of("post", Map.of("summary", "Update rider GPS location")));
        paths.put("/api/riders/{id}/offers", Map.of("get", Map.of("summary", "List active rider dispatch offers")));
        paths.put("/api/riders/{id}/offers/{offerId}/accept", Map.of("post", Map.of("summary", "Atomically accept dispatch offer")));
        paths.put("/api/payments/webhook", Map.of("post", Map.of("summary", "Signed payment provider webhook")));
        paths.put("/api/support/ask", Map.of("post", Map.of("summary", "Grounded AI order support")));

        return Mono.just(Map.of(
                "openapi", "3.0.3",
                "info", Map.of(
                        "title", "Tomato Live API",
                        "version", "1.0.0",
                        "description", "Public endpoints for Tomato Live dispatch, payment, tracking, and AI support"
                ),
                "servers", List.of(Map.of("url", "/")),
                "paths", paths
        ));
    }
}

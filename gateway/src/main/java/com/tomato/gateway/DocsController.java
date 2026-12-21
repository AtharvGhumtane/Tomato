package com.tomato.gateway;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.util.Map;

@RestController
public class DocsController {

    @GetMapping(value = "/docs", produces = MediaType.APPLICATION_JSON_VALUE)
    public Mono<Map<String, Object>> docsPlaceholder() {
        return Mono.just(Map.of(
                "service", "tomato-gateway",
                "status", "skeleton",
                "message", "API documentation placeholder; full OpenAPI spec will be aggregated in Phase 2+."
        ));
    }
}

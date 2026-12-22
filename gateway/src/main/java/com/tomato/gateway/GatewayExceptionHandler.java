package com.tomato.gateway;

import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.ServerWebInputException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

@Component
@Order(-2)
public class GatewayExceptionHandler implements WebExceptionHandler {

    private final ApiErrorWriter apiErrorWriter;

    public GatewayExceptionHandler(ApiErrorWriter apiErrorWriter) {
        this.apiErrorWriter = apiErrorWriter;
    }

    @Override
    public Mono<Void> handle(ServerWebExchange exchange, Throwable exception) {
        if (exchange.getResponse().isCommitted()) {
            return Mono.error(exception);
        }
        if (exception instanceof ServerWebInputException) {
            return apiErrorWriter.write(exchange, HttpStatus.BAD_REQUEST, "MALFORMED_JSON", "Malformed request body");
        }
        if (exception instanceof ResponseStatusException statusException) {
            HttpStatus status = HttpStatus.valueOf(statusException.getStatusCode().value());
            return apiErrorWriter.write(exchange, status, status.name(),
                    statusException.getReason() == null ? status.getReasonPhrase() : statusException.getReason());
        }
        return apiErrorWriter.write(exchange, HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR", "An unexpected error occurred");
    }
}

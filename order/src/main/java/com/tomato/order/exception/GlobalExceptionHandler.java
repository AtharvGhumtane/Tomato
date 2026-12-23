package com.tomato.order.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DatabindException;

import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleStatus(ResponseStatusException ex, HttpServletRequest req) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        return ResponseEntity.status(ex.getStatusCode()).body(errorBody(status.name(), ex.getReason(), req));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        Map<String, String> fields = new TreeMap<>();
        ex.getBindingResult().getFieldErrors().forEach(e ->
                fields.putIfAbsent(e.getField(), String.valueOf(e.getDefaultMessage())));
        return invalidFields(fields, req);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<Map<String, Object>> handleMissingHeader(MissingRequestHeaderException ex, HttpServletRequest req) {
        return ResponseEntity.badRequest().body(errorBody("MISSING_HEADER", ex.getMessage(), req));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleMalformedJson(HttpMessageNotReadableException ex, HttpServletRequest req) {
        if (ex.getCause() instanceof DatabindException cause && !cause.getPath().isEmpty()) {
            String field = cause.getPath().stream()
                    .map(ref -> ref.getPropertyName() != null ? "." + ref.getPropertyName() : "[" + ref.getIndex() + "]")
                    .collect(Collectors.joining()).substring(1);
            return invalidFields(Map.of(field, "is missing or has the wrong type"), req);
        }
        return ResponseEntity.badRequest().body(errorBody("MALFORMED_JSON", "Malformed JSON request", req));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleWrongType(MethodArgumentTypeMismatchException ex, HttpServletRequest req) {
        return ResponseEntity.badRequest().body(errorBody("INVALID_REQUEST", "Invalid value for " + ex.getName(), req));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex, HttpServletRequest req) {
        if (ex instanceof ErrorResponse errorResponse) {
            HttpStatus status = HttpStatus.valueOf(errorResponse.getStatusCode().value());
            String message = errorResponse.getBody().getDetail();
            return ResponseEntity.status(errorResponse.getStatusCode()).body(errorBody(
                    status.name(), message != null ? message : status.getReasonPhrase(), req));
        }
        return ResponseEntity.internalServerError().body(errorBody("INTERNAL_ERROR", "An unexpected error occurred", req));
    }

    private ResponseEntity<Map<String, Object>> invalidFields(Map<String, String> fields, HttpServletRequest req) {
        return ResponseEntity.badRequest().body(errorBody(
                "INVALID_REQUEST", "Invalid value for " + String.join(", ", fields.keySet()), fields, req));
    }

    private Map<String, Object> errorBody(String code, String message, HttpServletRequest req) {
        return errorBody(code, message, Map.of(), req);
    }

    private Map<String, Object> errorBody(String code, String message, Map<String, String> details, HttpServletRequest req) {
        String requestId = req.getHeader("X-Request-Id");
        if (requestId == null || requestId.isBlank()) {
            requestId = "req_" + UUID.randomUUID();
        }
        return Map.of("error", Map.of(
                "code", code,
                "message", message != null ? message : code,
                "requestId", requestId,
                "details", details
        ));
    }
}

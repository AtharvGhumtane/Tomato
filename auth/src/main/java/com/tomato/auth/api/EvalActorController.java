package com.tomato.auth.api;

import com.tomato.auth.application.EvalProvisioningService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@RestController
@RequestMapping("/api/eval")
public class EvalActorController {

    private final EvalProvisioningService provisioningService;
    private final boolean evalEnabled;

    public EvalActorController(
            EvalProvisioningService provisioningService,
            @Value("${EVAL_ENABLED:false}") boolean evalEnabled) {
        this.provisioningService = provisioningService;
        this.evalEnabled = evalEnabled;
    }

    public record NearPoint(
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng) {}

    public record EvalActorsRequest(
            @Min(0) @Max(500) int riders,
            @Min(0) @Max(100) int restaurants,
            @Min(0) @Max(1000) int customers,
            @NotNull @Valid NearPoint near,
            @Min(1) @Max(20) Integer rider_capacity) {

        public EvalActorsRequest {
            rider_capacity = rider_capacity == null ? 2 : rider_capacity;
        }
    }

    public record RiderActor(String id, String token, int capacity) {}
    public record SimpleActor(String id, String token) {}
    public record EvalActorsResponse(
            List<RiderActor> riders,
            List<SimpleActor> restaurants,
            List<SimpleActor> customers) {}

    @PostMapping("/actors")
    public EvalActorsResponse provisionActors(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody EvalActorsRequest request) {
        if (!evalEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Evaluation provisioning is disabled");
        }
        return provisioningService.provision(idempotencyKey, request);
    }
}

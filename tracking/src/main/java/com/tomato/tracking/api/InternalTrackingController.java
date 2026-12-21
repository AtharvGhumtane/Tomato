package com.tomato.tracking.api;

import com.tomato.tracking.application.TrackingService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/internal/orders")
public class InternalTrackingController {

    private final TrackingService trackingService;

    public InternalTrackingController(TrackingService trackingService) {
        this.trackingService = trackingService;
    }

    @GetMapping("/{id}/tracking")
    public Map<String, Object> getTracking(
            @PathVariable String id,
            @RequestHeader(value = "X-User-Authorization", required = false) String userAuthHeader,
            HttpServletRequest req) {
        String scope = (String) req.getAttribute("serviceScope");
        if (!"tracking:read".equals(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing tracking:read scope");
        }
        if (userAuthHeader == null || !userAuthHeader.startsWith("Bearer ")) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing user authorization");
        }

        TrackingService.TrackingSnapshot snapshot = trackingService.getAuthorizedSnapshot(id, userAuthHeader);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_id", snapshot.order_id());
        result.put("status", snapshot.status());
        result.put("rider_location", snapshot.rider_location());
        result.put("eta_minutes", snapshot.eta_minutes());
        result.put("as_of", snapshot.as_of());
        result.put("stale", snapshot.stale());
        return result;
    }
}

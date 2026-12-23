package com.tomato.dispatch.api;

import com.tomato.dispatch.application.DispatchService;
import com.tomato.dispatch.application.LocationService;
import com.tomato.dispatch.persistence.RiderRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/riders")
public class RiderController {

    private final LocationService locationService;
    private final DispatchService dispatchService;
    private final RiderRepository riderRepository;
    /** Riders are never deleted, so each is looked up once and later pings only write to Redis. */
    private final Set<String> knownRiders = ConcurrentHashMap.newKeySet();

    public RiderController(LocationService locationService, DispatchService dispatchService,
                           RiderRepository riderRepository) {
        this.locationService = locationService;
        this.dispatchService = dispatchService;
        this.riderRepository = riderRepository;
    }

    public record LocationRequest(
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng,
            String timestamp) {}

    @PostMapping("/{id}/location")
    public Map<String, Object> updateLocation(
            @PathVariable String id,
            @Valid @RequestBody LocationRequest req,
            HttpServletRequest httpReq) {
        requireSameRider(id, httpReq);
        if (!knownRiders.contains(id)) {
            if (!riderRepository.existsById(id)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This rider is not approved yet");
            }
            knownRiders.add(id);
        }
        Instant receivedAt = locationService.recordLocation(id, req.lat(), req.lng());
        return Map.of("rider_id", id, "received_at", receivedAt.toString());
    }

    @GetMapping("/{id}/offers")
    public Map<String, List<DispatchService.OfferView>> getOffers(
            @PathVariable String id,
            HttpServletRequest httpReq) {
        requireSameRider(id, httpReq);
        return Map.of("offers", dispatchService.listActiveOffersForRider(id));
    }

    @PostMapping("/{id}/offers/{offerId}/accept")
    public DispatchService.AcceptResult acceptOffer(
            @PathVariable String id,
            @PathVariable String offerId,
            HttpServletRequest httpReq) {
        requireSameRider(id, httpReq);
        return dispatchService.acceptOffer(id, offerId);
    }

    private void requireSameRider(String pathRiderId, HttpServletRequest req) {
        String actorId = (String) req.getAttribute("actorId");
        String actorRole = (String) req.getAttribute("actorRole");
        if (!"RIDER".equals(actorRole) || !pathRiderId.equals(actorId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Rider access denied");
        }
    }
}

package com.tomato.dispatch.api;

import com.tomato.dispatch.domain.Rider;
import com.tomato.dispatch.persistence.RiderRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/internal/riders")
public class InternalRiderController {

    private final RiderRepository riderRepository;
    private final StringRedisTemplate redisTemplate;

    public InternalRiderController(RiderRepository riderRepository, StringRedisTemplate redisTemplate) {
        this.riderRepository = riderRepository;
        this.redisTemplate = redisTemplate;
    }

    public record ProvisionRiderRequest(
            @NotBlank String id,
            @Min(1) @Max(20) int capacity,
            @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") Double lng) {}

    /** With a location the rider is online at once. Without one they come online by sending their first location. */
    @PostMapping
    @Transactional
    public Map<String, Object> provision(@Valid @RequestBody ProvisionRiderRequest req) {
        Optional<Rider> existing = riderRepository.findById(req.id());
        if (existing.isPresent()) {
            Rider r = existing.get();
            if (r.getCapacity() != req.capacity()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Rider already exists with different capacity");
            }
        } else {
            riderRepository.save(new Rider(req.id(), req.capacity(), true));
        }
        if (req.lat() != null && req.lng() != null) {
            goOnline(req.id(), req.lat(), req.lng());
        }
        return Map.of("id", req.id(), "created", true);
    }

    private void goOnline(String riderId, double lat, double lng) {
        try {
            long nowMs = System.currentTimeMillis();
            redisTemplate.opsForGeo().add("geo:riders", new Point(lng, lat), riderId);
            redisTemplate.opsForZSet().add("rider:last_seen", riderId, nowMs);
            String locKey = "rider:loc:" + riderId;
            redisTemplate.opsForHash().putAll(locKey, Map.of(
                    "lat", String.valueOf(lat),
                    "lng", String.valueOf(lng),
                    "received_ms", String.valueOf(nowMs)
            ));
            redisTemplate.expire(locKey, Duration.ofSeconds(120));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Redis unavailable during rider provisioning");
        }
    }
}

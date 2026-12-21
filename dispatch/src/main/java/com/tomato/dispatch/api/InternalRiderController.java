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
            @DecimalMin("-90.0") @DecimalMax("90.0") double lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double lng) {}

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

        try {
            long nowMs = System.currentTimeMillis();
            redisTemplate.opsForGeo().add("geo:riders", new Point(req.lng(), req.lat()), req.id());
            redisTemplate.opsForZSet().add("rider:last_seen", req.id(), nowMs);
            String locKey = "rider:loc:" + req.id();
            redisTemplate.opsForHash().putAll(locKey, Map.of(
                    "lat", String.valueOf(req.lat()),
                    "lng", String.valueOf(req.lng()),
                    "received_ms", String.valueOf(nowMs)
            ));
            redisTemplate.expire(locKey, Duration.ofSeconds(120));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Redis unavailable during rider provisioning");
        }

        return Map.of("id", req.id(), "created", true);
    }
}

package com.tomato.order.api;

import com.tomato.order.domain.Restaurant;
import com.tomato.order.persistence.RestaurantRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/internal/restaurants")
public class InternalRestaurantController {

    private final RestaurantRepository restaurantRepository;

    public InternalRestaurantController(RestaurantRepository restaurantRepository) {
        this.restaurantRepository = restaurantRepository;
    }

    public record ProvisionRestaurantRequest(
            @NotBlank String id,
            @NotBlank String owner_identity_id,
            @NotBlank String name,
            @DecimalMin("-90.0") @DecimalMax("90.0") double pickup_lat,
            @DecimalMin("-180.0") @DecimalMax("180.0") double pickup_lng,
            boolean menu_required) {}

    @PostMapping
    @Transactional
    public Map<String, Object> provision(@Valid @RequestBody ProvisionRestaurantRequest req) {
        Optional<Restaurant> existing = restaurantRepository.findById(req.id());
        if (existing.isPresent()) {
            Restaurant r = existing.get();
            if (!r.getOwnerIdentityId().equals(req.owner_identity_id())
                    || !r.getName().equals(req.name())
                    || Double.compare(r.getPickupLat(), req.pickup_lat()) != 0
                    || Double.compare(r.getPickupLng(), req.pickup_lng()) != 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Restaurant already exists with different attributes");
            }
            return Map.of("id", r.getId(), "created", true);
        }

        Restaurant restaurant = new Restaurant(
                req.id(), req.owner_identity_id(), req.name(), req.pickup_lat(), req.pickup_lng(), true);
        if (req.menu_required()) {
            restaurant.requireMenu();
        }
        restaurantRepository.save(restaurant);
        return Map.of("id", restaurant.getId(), "created", true);
    }
}

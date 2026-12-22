package com.tomato.order.api;

import com.tomato.order.application.MenuService;
import com.tomato.order.application.MenuService.DishInput;
import com.tomato.order.application.RestaurantQueryService;
import com.tomato.order.application.RestaurantQueryService.RestaurantView;
import com.tomato.order.application.RestaurantQueryService.Search;
import com.tomato.order.application.RestaurantQueryService.Sort;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {

    private final RestaurantQueryService restaurants;
    private final MenuService menus;

    public RestaurantController(RestaurantQueryService restaurants, MenuService menus) {
        this.restaurants = restaurants;
        this.menus = menus;
    }

    @GetMapping
    public Map<String, List<RestaurantView>> search(
            @RequestParam(required = false) @Size(max = 100) String q,
            @RequestParam(defaultValue = "false") boolean vegetarian,
            @RequestParam(defaultValue = "NAME") Sort sort,
            @RequestParam(required = false) @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @RequestParam(required = false) @DecimalMin("-180.0") @DecimalMax("180.0") Double lng) {
        return Map.of("restaurants", restaurants.search(new Search(q, vegetarian, sort, lat, lng)));
    }

    @GetMapping("/mine")
    public Map<String, List<RestaurantView>> mine(@RequestAttribute String actorId, @RequestAttribute String actorRole) {
        requireOwner(actorRole);
        return Map.of("restaurants", restaurants.ownedBy(actorId));
    }

    @PostMapping("/{id}/menu")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Integer> addDish(@PathVariable String id, @Valid @RequestBody DishInput dish,
                                        @RequestAttribute String actorId, @RequestAttribute String actorRole) {
        requireOwner(actorRole);
        return Map.of("id", menus.add(id, actorId, dish));
    }

    @PutMapping("/{id}/menu/{dishId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateDish(@PathVariable String id, @PathVariable int dishId, @Valid @RequestBody DishInput dish,
                           @RequestAttribute String actorId, @RequestAttribute String actorRole) {
        requireOwner(actorRole);
        menus.update(id, dishId, actorId, dish);
    }

    @DeleteMapping("/{id}/menu/{dishId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeDish(@PathVariable String id, @PathVariable int dishId,
                           @RequestAttribute String actorId, @RequestAttribute String actorRole) {
        requireOwner(actorRole);
        menus.remove(id, dishId, actorId);
    }

    private static void requireOwner(String role) {
        if (!"RESTAURANT".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only restaurants can edit menus");
        }
    }
}

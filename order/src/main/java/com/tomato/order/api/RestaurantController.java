package com.tomato.order.api;

import com.tomato.order.application.OrderQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/restaurants")
public class RestaurantController {

    private final OrderQueryService orderQueryService;

    public RestaurantController(OrderQueryService orderQueryService) {
        this.orderQueryService = orderQueryService;
    }

    @GetMapping
    public Map<String, List<OrderQueryService.RestaurantView>> list() {
        return Map.of("restaurants", orderQueryService.listRestaurants());
    }
}

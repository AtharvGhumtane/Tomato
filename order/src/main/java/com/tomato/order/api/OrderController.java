package com.tomato.order.api;

import com.tomato.order.application.OrderQueryService;
import com.tomato.order.application.OrderService;
import com.tomato.order.application.StatusTransitionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;
    private final StatusTransitionService statusTransitionService;
    private final OrderQueryService orderQueryService;

    public OrderController(OrderService orderService, StatusTransitionService statusTransitionService,
                           OrderQueryService orderQueryService) {
        this.orderQueryService = orderQueryService;
        this.orderService = orderService;
        this.statusTransitionService = statusTransitionService;
    }

    public record StatusRequest(@NotBlank String status, String reason) {}

    @PostMapping
    public ResponseEntity<OrderService.OrderSummaryResponse> createOrder(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @Valid @RequestBody OrderService.CreateOrderRequest req,
            HttpServletRequest httpReq) {
        String actorId = (String) httpReq.getAttribute("actorId");
        String actorRole = (String) httpReq.getAttribute("actorRole");
        OrderService.OrderSummaryResponse resp = orderService.createOrder(actorId, actorRole, idempotencyKey, req, requestId);
        return ResponseEntity.status(HttpStatus.CREATED).body(resp);
    }

    @GetMapping
    public Map<String, List<OrderQueryService.OrderView>> listOrders(HttpServletRequest httpReq) {
        List<OrderQueryService.OrderView> orders = orderQueryService.listOrders(
                (String) httpReq.getAttribute("actorId"), (String) httpReq.getAttribute("actorRole"));
        boolean readOnly = Boolean.TRUE.equals(httpReq.getAttribute("readOnly"));
        return Map.of("orders", readOnly
                ? orders.stream().map(OrderQueryService.OrderView::withRoughAddress).toList() : orders);
    }

    @GetMapping("/{id}")
    public OrderService.OrderDetailResponse getOrder(
            @PathVariable String id,
            HttpServletRequest httpReq) {
        String actorId = (String) httpReq.getAttribute("actorId");
        String actorRole = (String) httpReq.getAttribute("actorRole");
        return orderService.getOrder(id, actorId, actorRole);
    }

    @PostMapping("/{id}/status")
    public OrderService.OrderSummaryResponse updateStatus(
            @PathVariable String id,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @Valid @RequestBody StatusRequest req,
            HttpServletRequest httpReq) {
        String actorId = (String) httpReq.getAttribute("actorId");
        String actorRole = (String) httpReq.getAttribute("actorRole");
        return statusTransitionService.transition(id, req.status(), req.reason(), actorId, actorRole, requestId);
    }
}

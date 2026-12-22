package com.tomato.payment.api;

import com.tomato.payment.application.DemoCheckoutService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/payments/demo")
public class DemoCheckoutController {

    private final DemoCheckoutService demoCheckoutService;

    public DemoCheckoutController(DemoCheckoutService demoCheckoutService) {
        this.demoCheckoutService = demoCheckoutService;
    }

    public record DemoPaymentRequest(@NotBlank String order_id) {}

    @PostMapping
    public Map<String, Object> pay(
            @RequestHeader(value = "Authorization", required = false) String userAuthHeader,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @Valid @RequestBody DemoPaymentRequest req) {
        return demoCheckoutService.pay(req.order_id(), userAuthHeader, requestId);
    }
}

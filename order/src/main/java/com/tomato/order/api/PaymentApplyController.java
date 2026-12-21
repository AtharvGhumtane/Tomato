package com.tomato.order.api;

import com.tomato.order.application.PaymentApplyService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/internal/payments/apply")
public class PaymentApplyController {

    private final PaymentApplyService paymentApplyService;

    public PaymentApplyController(PaymentApplyService paymentApplyService) {
        this.paymentApplyService = paymentApplyService;
    }

    public record ApplyPaymentRequest(
            @NotBlank String provider_event_id,
            @NotBlank String order_id,
            @Min(0) long amount) {}

    @PostMapping
    public PaymentApplyService.ApplyPaymentResponse apply(
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @Valid @RequestBody ApplyPaymentRequest req,
            HttpServletRequest httpReq) {
        String scope = (String) httpReq.getAttribute("serviceScope");
        if (!"payment:apply".equals(scope)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Missing payment:apply scope");
        }
        return paymentApplyService.apply(req.provider_event_id(), req.order_id(), req.amount(), requestId);
    }
}

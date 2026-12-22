package com.tomato.order;

import com.tomato.order.application.MenuService;
import com.tomato.order.application.OrderService;
import com.tomato.order.application.PaymentApplyService;
import com.tomato.order.application.StatusTransitionService;
import com.tomato.order.config.ServiceTokenProvider;
import com.tomato.order.domain.*;
import com.tomato.order.persistence.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OrderPhase3Test {

    private OrderRepository orderRepository;
    private OrderItemRepository orderItemRepository;
    private RestaurantRepository restaurantRepository;
    private RequestKeyRepository requestKeyRepository;
    private PaymentApplicationRepository paymentApplicationRepository;
    private OrderAuditRepository orderAuditRepository;
    private OutboxRepository outboxRepository;
    private OrderService orderService;
    private PaymentApplyService paymentApplyService;
    private StatusTransitionService statusTransitionService;

    private final Map<String, Order> orders = new HashMap<>();
    private final Map<RequestKeyId, RequestKey> keys = new HashMap<>();
    private final Map<String, PaymentApplication> payments = new HashMap<>();

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        orderItemRepository = mock(OrderItemRepository.class);
        restaurantRepository = mock(RestaurantRepository.class);
        requestKeyRepository = mock(RequestKeyRepository.class);
        paymentApplicationRepository = mock(PaymentApplicationRepository.class);
        orderAuditRepository = mock(OrderAuditRepository.class);
        outboxRepository = mock(OutboxRepository.class);

        when(restaurantRepository.findById("restaurant_demo"))
                .thenReturn(Optional.of(new Restaurant("restaurant_demo", "restaurant_demo", "Demo Restaurant", 19.076, 72.8777, true)));

        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> {
            Order o = inv.getArgument(0);
            orders.put(o.getId(), o);
            return o;
        });
        when(orderRepository.findById(anyString())).thenAnswer(inv -> Optional.ofNullable(orders.get(inv.getArgument(0))));
        when(orderRepository.findByIdForUpdate(anyString())).thenAnswer(inv -> Optional.ofNullable(orders.get(inv.getArgument(0))));

        when(requestKeyRepository.findById(any(RequestKeyId.class)))
                .thenAnswer(inv -> Optional.ofNullable(keys.get(inv.getArgument(0))));
        when(requestKeyRepository.save(any(RequestKey.class))).thenAnswer(inv -> {
            RequestKey rk = inv.getArgument(0);
            keys.put(new RequestKeyId(rk.getPrincipalId(), rk.getKey()), rk);
            return rk;
        });

        when(paymentApplicationRepository.findById(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(payments.get(inv.getArgument(0))));
        when(paymentApplicationRepository.save(any(PaymentApplication.class))).thenAnswer(inv -> {
            PaymentApplication pa = inv.getArgument(0);
            payments.put(pa.getProviderEventId(), pa);
            return pa;
        });

        ObjectMapper mapper = new ObjectMapper();
        orderService = new OrderService(orderRepository, orderItemRepository, restaurantRepository,
                requestKeyRepository, orderAuditRepository, outboxRepository, mapper,
                mock(JdbcTemplate.class), new ServiceTokenProvider("/nonexistent"), mock(MenuService.class));
        paymentApplyService = new PaymentApplyService(orderRepository, paymentApplicationRepository,
                orderAuditRepository, outboxRepository, mapper);
        statusTransitionService = new StatusTransitionService(orderRepository, restaurantRepository,
                orderAuditRepository, outboxRepository, new ServiceTokenProvider("/nonexistent"), mapper,
                mock(org.springframework.transaction.PlatformTransactionManager.class), "http://dispatch:8080");
    }

    private OrderService.CreateOrderRequest sampleRequest(long unitPrice) {
        return new OrderService.CreateOrderRequest(
                "restaurant_demo",
                List.of(new OrderService.ItemInput("Tomato meal", 2, unitPrice)),
                new OrderService.DeliveryAddress(19.08, 72.88));
    }

    @Test
    void idempotentCreateAndConflictOnAlteredPayload() {
        var first = orderService.createOrder("customer_demo", "CUSTOMER", "idem-1", sampleRequest(250), "req_1");
        assertEquals("PLACED", first.status());
        assertEquals(500L, first.total());

        var replay = orderService.createOrder("customer_demo", "CUSTOMER", "idem-1", sampleRequest(250), "req_2");
        assertEquals(first.id(), replay.id());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> orderService.createOrder("customer_demo", "CUSTOMER", "idem-1", sampleRequest(300), "req_3"));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    void cannotAcceptUnpaidThenPaidAllowsAcceptAndReady() {
        var created = orderService.createOrder("customer_demo", "CUSTOMER", "idem-2", sampleRequest(250), "req_1");

        ResponseStatusException unpaid = assertThrows(ResponseStatusException.class,
                () -> statusTransitionService.transition(created.id(), "ACCEPTED", "go", "restaurant_demo", "RESTAURANT", "req_2"));
        assertEquals(HttpStatus.CONFLICT, unpaid.getStatusCode());

        var mismatch = paymentApplyService.apply("evt_bad", created.id(), 499L, "req_3");
        assertEquals("AMOUNT_MISMATCH", mismatch.outcome());

        var paid = paymentApplyService.apply("evt_ok", created.id(), 500L, "req_4");
        assertEquals("PAID", paid.outcome());

        var dup = paymentApplyService.apply("evt_ok_2", created.id(), 500L, "req_5");
        assertEquals("DUPLICATE_PAYMENT_REFUND_REQUIRED", dup.outcome());

        var accepted = statusTransitionService.transition(created.id(), "ACCEPTED", "ok", "restaurant_demo", "RESTAURANT", "req_6");
        assertEquals("ACCEPTED", accepted.status());

        var ready = statusTransitionService.transition(created.id(), "READY", "packed", "restaurant_demo", "RESTAURANT", "req_7");
        assertEquals("READY", ready.status());
    }

    @Test
    void cancelledOrderStaysCancelledAndPaymentRequiresRefund() {
        var created = orderService.createOrder("customer_demo", "CUSTOMER", "idem-3", sampleRequest(250), "req_1");
        var cancelled = statusTransitionService.transition(created.id(), "CANCELLED", "changed mind", "customer_demo", "CUSTOMER", "req_2");
        assertEquals("CANCELLED", cancelled.status());

        var pay = paymentApplyService.apply("evt_cancel", created.id(), 500L, "req_3");
        assertEquals("CANCELLED_REFUND_REQUIRED", pay.outcome());
        assertEquals("CANCELLED", pay.order_status());
    }

    @Test
    void pickedUpOrderCannotBeCancelled() {
        var created = orderService.createOrder("customer_demo", "CUSTOMER", "idem-4", sampleRequest(250), "req_1");
        paymentApplyService.apply("evt_p", created.id(), 500L, "req_2");
        statusTransitionService.transition(created.id(), "ACCEPTED", null, "restaurant_demo", "RESTAURANT", "req_3");
        statusTransitionService.transition(created.id(), "READY", null, "restaurant_demo", "RESTAURANT", "req_4");
        statusTransitionService.transition(created.id(), "PICKED_UP", null, "admin_demo", "ADMIN", "req_5");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> statusTransitionService.transition(created.id(), "CANCELLED", "late", "admin_demo", "ADMIN", "req_6"));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }
}

package com.tomato.order;

import com.tomato.order.application.PaymentApplyService;
import com.tomato.order.messaging.DispatchEventConsumer;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

class DispatchEventConsumerTest {

    @Test
    void duplicatePaymentApplyEventIsAppliedOnlyOnce() {
        JdbcTemplate jdbc = new InboxJdbcTemplate();
        RecordingPaymentApplyService paymentApplyService = new RecordingPaymentApplyService();

        DispatchEventConsumer consumer = new DispatchEventConsumer(
                jdbc, null, paymentApplyService, new ObjectMapper());
        String payload = """
                {
                  "eventId": "4c28cf05-3a4b-4bdb-ae41-a4f3d9b22098",
                  "type": "payment.apply.requested",
                  "correlationId": "req_test",
                  "data": {
                    "providerEventId": "provider-event-1",
                    "orderId": "order_1",
                    "amount": 500
                  }
                }
                """;

        consumer.onEvent(payload);
        consumer.onEvent(payload);

        org.junit.jupiter.api.Assertions.assertEquals(1, paymentApplyService.calls);
    }

    private static final class InboxJdbcTemplate extends JdbcTemplate {
        private int inserts;

        @Override
        public int update(String sql, Object... args) {
            return inserts++ == 0 ? 1 : 0;
        }
    }

    private static final class RecordingPaymentApplyService extends PaymentApplyService {
        private int calls;

        private RecordingPaymentApplyService() {
            super(null, null, null, null, null);
        }

        @Override
        public ApplyPaymentResponse apply(String providerEventId, String orderId, long amount, String requestId) {
            calls++;
            return new ApplyPaymentResponse(providerEventId, "PAID", "PLACED");
        }
    }
}
